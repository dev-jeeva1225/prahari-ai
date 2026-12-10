package ai.prahari.provider;

/**
 * One provider attempt within a request, recorded for the request log and dashboard.
 *
 * @param outcome {@code success}, {@code failed}, {@code skipped} (circuit open) or {@code rejected} (non-retryable)
 */
public record Attempt(String provider, String model, String outcome, int status, String reason, long latencyMs) {
}
