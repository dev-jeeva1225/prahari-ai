package ai.prahari.gateway;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.budget.BudgetService;
import ai.prahari.cache.CacheKeys;
import ai.prahari.cache.ResponseCache;
import ai.prahari.pii.RedactionSession;
import ai.prahari.provider.Attempt;
import ai.prahari.provider.FaultPlan;
import ai.prahari.provider.Usage;
import ai.prahari.tenancy.ApiKeyPrincipal;
import ai.prahari.tenancy.Policy;

/**
 * Mutable state for one gateway request as it moves through the pipeline. Everything the
 * request log, response headers and demo trace need is collected here.
 */
public final class GatewayContext {

    /** Options set by trusted server-side callers (the demo runner); never from client input. */
    public record Overrides(FaultPlan faultPlan, CircuitBreakerRegistry breakers, boolean bypassRateLimit) {
        public static final Overrides NONE = new Overrides(FaultPlan.NONE, null, false);
    }

    final String requestId;
    final long startNanos = System.nanoTime();
    final Map<String, Double> stageMillis = new LinkedHashMap<>();
    final List<Attempt> attempts = new ArrayList<>();
    final Overrides overrides;

    ApiKeyPrincipal principal;
    Policy.PiiMode piiMode;
    String modelAlias;
    boolean stream;
    boolean includeUsage;
    ObjectNode request;
    RedactionSession redaction;
    CacheKeys.Keys cacheKeys;
    String cacheBypassReason;
    ResponseCache.Lookup lookup;
    BudgetService.Reservation reservation = BudgetService.Reservation.NONE;
    String provider;
    String upstreamModel;
    Usage usage = Usage.NONE;
    BigDecimal costInr = BigDecimal.ZERO;
    BigDecimal savedInr = BigDecimal.ZERO;
    String promptRedacted;
    /** The caller asked to see the masked prompt ({@code x-prahari-show-redacted}). */
    boolean showRedacted;
    String responseRedacted;
    /** What the output guard did: null (nothing found), "MASK" or "REPLACE", and how many phrases it found. */
    String outputGuardAction;
    int outputGuardHits;
    String errorCode;
    int httpStatus = 200;
    /** True once a streamed response has been committed: errors can then only be reported in-band. */
    boolean committed;

    public GatewayContext(String requestId, Overrides overrides) {
        this.requestId = requestId;
        this.overrides = overrides;
    }

    public <T> T time(String stage, Supplier<T> work) {
        long t0 = System.nanoTime();
        try {
            return work.get();
        } finally {
            stageMillis.merge(stage, (System.nanoTime() - t0) / 1_000_000.0, Double::sum);
        }
    }

    public void time(String stage, Runnable work) {
        time(stage, () -> {
            work.run();
            return null;
        });
    }

    long elapsedMillis() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    public String requestId() {
        return requestId;
    }

    public String cacheOutcome() {
        if (lookup != null) {
            return lookup.outcome().name().toLowerCase();
        }
        return "bypass";
    }

    public ResponseCache.Lookup lookup() {
        return lookup;
    }

    public List<Attempt> attempts() {
        return attempts;
    }

    public Map<String, Double> stageMillis() {
        return stageMillis;
    }

    public RedactionSession redaction() {
        return redaction;
    }

    public String provider() {
        return provider;
    }

    public BigDecimal costInr() {
        return costInr;
    }

    public BigDecimal savedInr() {
        return savedInr;
    }

    public String promptRedacted() {
        return promptRedacted;
    }

    public String responseRedacted() {
        return responseRedacted;
    }

    public String cacheBypassReason() {
        return cacheBypassReason;
    }
}
