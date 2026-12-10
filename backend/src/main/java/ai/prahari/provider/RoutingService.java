package ai.prahari.provider;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *   <li>Only retryable failures (timeouts, 429, 5xx, connection errors, and a provider rejecting
 *       Prahari's own key or model name) move on to the next provider. A 400-class rejection of the
 *       request itself is returned at once.</li>
 *   <li>For streaming, the first chunk is pulled before the response is committed, so a provider
 *       that fails before its first token can still be replaced. After that, no fallback; the caller
 *       reports how the stream ended through {@link StreamOutcome}.</li>
 *   <li>Messages returned to callers are generic. Provider names and upstream error text stay in
 *       logs and request attempts.</li>
 * </ul>
 */
@Service
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);

    public record ChatResult(ProviderResponse response, String provider, String model) {
    }

    /**
     * A primed stream. The caller must call exactly one of {@link StreamOutcome#succeeded()} or
     * {@link StreamOutcome#failed(ProviderException)} when the stream ends, so the circuit breaker
     * and the attempt log see mid-stream failures.
     */
    public record StreamResult(ProviderStream stream, ObjectNode firstChunk, String provider, String model,
                               StreamOutcome outcome) {
    }

    /** Records how a stream that started successfully ended. Only the first call counts. */
    public static final class StreamOutcome {

        private final CircuitBreaker breaker;
        private final List<Attempt> attempts;
        private final int attemptIndex;
        private final long firstChunkNanos;
        private final AtomicBoolean reported = new AtomicBoolean();

        StreamOutcome(CircuitBreaker breaker, List<Attempt> attempts, int attemptIndex, long firstChunkNanos) {
            this.breaker = breaker;
            this.attempts = attempts;
            this.attemptIndex = attemptIndex;
            this.firstChunkNanos = firstChunkNanos;
        }

        /** No-op outcome for tests and callers that do not track breakers. */
        public static StreamOutcome none() {
            return new StreamOutcome(null, null, -1, 0);
        }

        /** The stream completed, or the caller went away: the provider did its job. */
        public void succeeded() {
            if (reported.compareAndSet(false, true) && breaker != null) {
                breaker.onSuccess(firstChunkNanos, TimeUnit.NANOSECONDS);
            }
        }

        /** The provider broke the stream after the first chunk. */
        public void failed(ProviderException e) {
            if (!reported.compareAndSet(false, true) || breaker == null) {
                return;
            }
            breaker.onError(firstChunkNanos, TimeUnit.NANOSECONDS, e);
            Attempt a = attempts.get(attemptIndex);
            attempts.set(attemptIndex, new Attempt(a.provider(), a.model(), "failed", e.status(), e.reason(), a.latencyMs()));
        }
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
        Outcome<ProviderResponse> o = execute(alias, body, breakers, attempts, false,
                (provider, payload) -> provider.chat(payload, options));
        return new ChatResult(o.value(), o.provider(), o.model());
    }

    public StreamResult stream(String alias, ObjectNode body, CallOptions options, CircuitBreakerRegistry breakers,
                               List<Attempt> attempts) {
        Outcome<Primed> o = execute(alias, body, breakers, attempts, true, (provider, payload) -> {
            ProviderStream stream = provider.stream(payload, options);
            try {
                return new Primed(stream, stream.next());
            } catch (ProviderException e) {
                stream.close();
                // Nothing has reached the caller yet, so any failure here can still fall back.
                throw e.asRetryable();
            } catch (RuntimeException e) {
                stream.close();
                throw e;
            }
        });
        return new StreamResult(o.value().stream(), o.value().first(), o.provider(), o.model(), o.streamOutcome());
    }

    private record Primed(ProviderStream stream, ObjectNode first) {
    }

    @FunctionalInterface
    private interface Call<T> {
        T invoke(LlmProvider provider, ObjectNode payload);
    }

    private record Outcome<T>(T value, String provider, String model, StreamOutcome streamOutcome) {
    }

    private <T> Outcome<T> execute(String alias, ObjectNode body, CircuitBreakerRegistry breakers,
                                   List<Attempt> attempts, boolean streaming, Call<T> call) {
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
                attempts.add(new Attempt(provider.name(), target.model(), "success", 200, null, nanos / 1_000_000));
                if (streaming) {
                    // The breaker is told once the stream ends, so mid-stream failures count too.
                    return new Outcome<>(value, provider.name(), target.model(),
                            new StreamOutcome(breaker, attempts, attempts.size() - 1, nanos));
                }
                breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
                return new Outcome<>(value, provider.name(), target.model(), null);
            } catch (ProviderException e) {
                long nanos = System.nanoTime() - start;
                log.info("Provider {} failed: status={} reason={} retryable={}", provider.name(), e.status(),
                        e.reason(), e.retryable());
                if (!e.retryable()) {
                    // The provider is healthy; the request was rejected. Do not trip the breaker or fall back.
                    breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
                    attempts.add(new Attempt(provider.name(), target.model(), "rejected", e.status(), e.reason(), nanos / 1_000_000));
                    int status = e.status() >= 400 && e.status() < 500 ? e.status() : 502;
                    throw new GatewayException(status, "upstream_error", e.reason(),
                            "The model provider rejected this request (HTTP " + status + "). Check the request parameters.");
                }
                breaker.onError(nanos, TimeUnit.NANOSECONDS, e);
                attempts.add(new Attempt(provider.name(), target.model(), "failed", e.status(), e.reason(), nanos / 1_000_000));
                countFallback(provider.name(), e.reason());
                last = e;
            } catch (RuntimeException e) {
                // A bug in an adapter must still release the breaker's permission, or a half-open
                // breaker can stay stuck rejecting every call.
                long nanos = System.nanoTime() - start;
                breaker.onError(nanos, TimeUnit.NANOSECONDS, e);
                attempts.add(new Attempt(provider.name(), target.model(), "failed", 500, "internal_error", nanos / 1_000_000));
                throw e;
            }
        }
        // Misconfiguration (our key or model name rejected) will not fix itself on retry: 502.
        // Everything else (timeouts, 429, 5xx, open circuits) is transient: 503 with Retry-After.
        boolean misconfigured = last != null && ProviderException.isProviderConfigFault(last.status());
        throw new GatewayException(misconfigured ? 502 : 503, "upstream_error", "all_providers_failed",
                "No model provider could complete this request for '" + alias + "'. Try again later.",
                last != null && !misconfigured ? last.retryAfter() : null);
    }

    private void countFallback(String provider, String reason) {
        meters.counter("prahari_provider_failures_total", "provider", provider, "reason", reason).increment();
    }
}
