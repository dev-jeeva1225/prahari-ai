package ai.prahari.provider;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.GatewayException;
import ai.prahari.common.PrahariProperties;

/**
 * Calls the providers of a model alias in order until one succeeds.
 *
 * <ul>
 *   <li>Each provider has a circuit breaker; an open circuit is skipped without a network call.</li>
 *   <li>Only retryable failures (timeouts, 429, 5xx, connection errors) move on to the next provider.
 *       A 400/401/403 means the request itself is wrong, so it is returned at once.</li>
 *   <li>For streaming, the first chunk is pulled before the response is committed, so a provider
 *       that fails before its first token can still be replaced. After that, no fallback.</li>
 * </ul>
 */
@Service
public class RoutingService {

    public record ChatResult(ProviderResponse response, String provider, String model) {
    }

    public record StreamResult(ProviderStream stream, ObjectNode firstChunk, String provider, String model) {
    }

    private final ProviderRegistry registry;
    private final CircuitBreakerRegistry sharedBreakers;
    private final MeterRegistry meters;

    public RoutingService(ProviderRegistry registry, MeterRegistry meters) {
        this.registry = registry;
        this.meters = meters;
        this.sharedBreakers = newBreakerRegistry();
        // 0 = closed, 1 = half-open, 2 = open (only for the shared breakers that real traffic uses)
        sharedBreakers.getEventPublisher().onEntryAdded(e -> {
            CircuitBreaker cb = e.getAddedEntry();
            meters.gauge("prahari_circuit_state", java.util.List.of(io.micrometer.core.instrument.Tag.of("provider", cb.getName())),
                    cb, b -> switch (b.getState()) {
                        case CLOSED, DISABLED -> 0;
                        case HALF_OPEN, METRICS_ONLY -> 1;
                        case OPEN, FORCED_OPEN -> 2;
                    });
        });
    }

    /** Circuit breaker settings: open after 50% failures over the last 20 calls (min 5); probe after 15 s. */
    public static CircuitBreakerRegistry newBreakerRegistry() {
        return CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .slowCallDurationThreshold(Duration.ofSeconds(20))
                .slowCallRateThreshold(80)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(2)
                .build());
    }

    public CircuitBreakerRegistry sharedBreakers() {
        return sharedBreakers;
    }

    public List<String> aliases() {
        return registry.aliases();
    }

    public boolean hasAlias(String alias) {
        return registry.route(alias).isPresent();
    }

    /** First provider in an alias's chain: used to estimate cost before the call and savings on cache hits. */
    public java.util.Optional<PrahariProperties.RouteTarget> primaryTarget(String alias) {
        return registry.route(alias).map(List::getFirst);
    }

    public ChatResult chat(String alias, ObjectNode body, CallOptions options, CircuitBreakerRegistry breakers,
                           List<Attempt> attempts) {
        return execute(alias, body, breakers, attempts, (provider, payload) -> provider.chat(payload, options))
                .map((r, p, m) -> new ChatResult(r, p, m));
    }

    public StreamResult stream(String alias, ObjectNode body, CallOptions options, CircuitBreakerRegistry breakers,
                               List<Attempt> attempts) {
        return execute(alias, body, breakers, attempts, (provider, payload) -> {
            ProviderStream stream = provider.stream(payload, options);
            try {
                ObjectNode first = stream.next();
                return new Primed(stream, first);
            } catch (RuntimeException e) {
                stream.close();
                throw e;
            }
        }).map((primed, p, m) -> new StreamResult(primed.stream(), primed.first(), p, m));
    }

    private record Primed(ProviderStream stream, ObjectNode first) {
    }

    @FunctionalInterface
    private interface Call<T> {
        T invoke(LlmProvider provider, ObjectNode payload);
    }

    @FunctionalInterface
    private interface Mapper<T, R> {
        R apply(T value, String provider, String model);
    }

    private record Outcome<T>(T value, String provider, String model) {
        <R> R map(Mapper<T, R> mapper) {
            return mapper.apply(value, provider, model);
        }
    }

    private <T> Outcome<T> execute(String alias, ObjectNode body, CircuitBreakerRegistry breakers,
                                   List<Attempt> attempts, Call<T> call) {
        var chain = registry.route(alias)
                .orElseThrow(() -> new GatewayException(404, "invalid_request_error", "model_not_found",
                        "Model '" + alias + "' does not exist. Available: " + registry.aliases()));
        ProviderException last = null;
        for (var target : chain) {
            LlmProvider provider = registry.provider(target.provider()).orElse(null);
            if (provider == null) {
                continue;
            }
            CircuitBreaker breaker = breakers.circuitBreaker(provider.name());
            if (!breaker.tryAcquirePermission()) {
                attempts.add(new Attempt(provider.name(), target.model(), "skipped", 503, "circuit_open", 0));
                last = ProviderException.circuitOpen(provider.name());
                countFallback(provider.name(), "circuit_open");
                continue;
            }
            ObjectNode payload = body.deepCopy();
            payload.put("model", target.model());
            long start = System.nanoTime();
            try {
                T value = call.invoke(provider, payload);
                long nanos = System.nanoTime() - start;
                breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
                attempts.add(new Attempt(provider.name(), target.model(), "success", 200, null, nanos / 1_000_000));
                return new Outcome<>(value, provider.name(), target.model());
            } catch (ProviderException e) {
                long nanos = System.nanoTime() - start;
                if (!e.retryable()) {
                    // The provider is healthy; the request was rejected. Do not trip the breaker or fall back.
                    breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
                    attempts.add(new Attempt(provider.name(), target.model(), "rejected", e.status(), e.reason(), nanos / 1_000_000));
                    throw new GatewayException(e.status() >= 400 && e.status() < 500 ? e.status() : 502,
                            "upstream_error", e.reason(), e.getMessage());
                }
                breaker.onError(nanos, TimeUnit.NANOSECONDS, e);
                attempts.add(new Attempt(provider.name(), target.model(), "failed", e.status(), e.reason(), nanos / 1_000_000));
                countFallback(provider.name(), e.reason());
                last = e;
            }
        }
        String detail = last != null ? last.getMessage() : "no provider available";
        throw new GatewayException(503, "upstream_error", "all_providers_failed",
                "All providers for '" + alias + "' failed. Last error: " + detail,
                last != null ? last.retryAfter() : null);
    }

    private void countFallback(String provider, String reason) {
        meters.counter("prahari_provider_failures_total", "provider", provider, "reason", reason).increment();
    }
}
