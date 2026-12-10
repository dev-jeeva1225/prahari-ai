package ai.prahari.provider;

import java.time.Duration;

/**
 * Per-call settings.
 *
 * @param timeout           time allowed for the whole response (non-streaming) or until the response
 *                          headers arrive (streaming)
 * @param faultPlan         request-scoped fault injection for the simulated provider; {@link FaultPlan#NONE} otherwise
 * @param streamIdleTimeout longest gap allowed between two lines of a streamed response
 * @param maxStreamDuration longest a streamed response may run in total; kept below the budget
 *                          reservation sweeper so a stream always settles before its hold is released
 */
public record CallOptions(Duration timeout, FaultPlan faultPlan, Duration streamIdleTimeout, Duration maxStreamDuration) {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
    public static final Duration DEFAULT_STREAM_IDLE_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration DEFAULT_MAX_STREAM_DURATION = Duration.ofMinutes(5);

    public CallOptions(Duration timeout, FaultPlan faultPlan) {
        this(timeout, faultPlan, DEFAULT_STREAM_IDLE_TIMEOUT, DEFAULT_MAX_STREAM_DURATION);
    }

    public static CallOptions defaults() {
        return new CallOptions(DEFAULT_TIMEOUT, FaultPlan.NONE);
    }
}
