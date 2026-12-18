package ai.prahari.observability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ai.prahari.provider.Attempt;

/** One row of the request log. Contains redacted text only, and only when the policy allows it. */
public record RequestLogEntry(
        UUID id,
        UUID tenantId,
        UUID apiKeyId,
        String keyPrefix,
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
        Map<String, Double> stageTimings,
        long latencyMs,
        boolean streamed,
        String promptRedacted,
        String responseRedacted,
        String outputGuardAction,
        int outputGuardHits,
        Instant createdAt) {
}
