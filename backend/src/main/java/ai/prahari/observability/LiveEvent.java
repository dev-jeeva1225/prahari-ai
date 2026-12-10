package ai.prahari.observability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ai.prahari.provider.Attempt;

/**
 * What open dashboards receive for each finished request. It carries no prompt or response text
 * and no key identifiers: anyone with a viewer session (including the public demo) can subscribe.
 */
public record LiveEvent(
        UUID id,
        String requestId,
        String modelAlias,
        String provider,
        String model,
        String status,
        int httpStatus,
        String errorCode,
        String cacheOutcome,
        Double similarity,
        int promptTokens,
        int completionTokens,
        BigDecimal costInr,
        BigDecimal savedInr,
        Map<String, Integer> redactionCounts,
        List<Attempt> fallbackChain,
        long latencyMs,
        boolean streamed,
        Instant createdAt) {

    static LiveEvent of(RequestLogEntry e) {
        return new LiveEvent(e.id(), e.requestId(), e.modelAlias(), e.provider(), e.model(), e.status(),
                e.httpStatus(), e.errorCode(), e.cacheOutcome(), e.similarity(), e.promptTokens(),
                e.completionTokens(), e.costInr(), e.savedInr(), e.redactionCounts(), e.fallbackChain(),
                e.latencyMs(), e.streamed(), e.createdAt());
    }
}
