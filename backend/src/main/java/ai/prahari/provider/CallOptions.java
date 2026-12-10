package ai.prahari.provider;

import java.time.Duration;

/**
 * Per-call settings.
 *
 * @param timeout     time allowed until the full response (non-streaming) or the response headers (streaming)
 * @param faultPlan   request-scoped fault injection for the simulated provider; {@link FaultPlan#NONE} otherwise
 */
public record CallOptions(Duration timeout, FaultPlan faultPlan) {

    public static CallOptions defaults() {
        return new CallOptions(Duration.ofSeconds(60), FaultPlan.NONE);
    }
}
