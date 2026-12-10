package ai.prahari.provider;

import java.time.Duration;

/**
 * A failed upstream call, classified once so routing can decide whether to fall back.
 *
 * <ul>
 *   <li>Retryable (provider-side): connection failures, timeouts, 408, 429, 5xx, and 401/402/403/404.
 *       The last group means Prahari's own provider key or model name is wrong; the caller's request
 *       is fine and another provider may serve it.</li>
 *   <li>Not retryable (caller-side): 400, 413, 422 and other 4xx, such as a content-policy refusal or
 *       an invalid parameter. These are returned without fallback.</li>
 * </ul>
 *
 * The message is for logs and request attempts only; it can contain upstream text and is never
 * shown to gateway callers.
 */
public class ProviderException extends RuntimeException {

    private final String provider;
    private final int status;
    private final boolean retryable;
    private final String reason;
    private final Duration retryAfter;

    public ProviderException(String provider, int status, boolean retryable, String reason, String message,
                             Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.provider = provider;
        this.status = status;
        this.retryable = retryable;
        this.reason = reason;
        this.retryAfter = retryAfter;
    }

    public static ProviderException fromStatus(String provider, int status, String message, Duration retryAfter) {
        boolean retryable = status == 408 || status == 429 || status >= 500 || isProviderConfigFault(status);
        String reason = switch (status) {
            case 408 -> "timeout";
            case 429 -> "rate_limited";
            case 401, 402, 403 -> "upstream_auth_failed";
            case 404 -> "upstream_not_found";
            default -> status >= 500 ? "upstream_error" : "rejected";
        };
        return new ProviderException(provider, status, retryable, reason, message, retryAfter, null);
    }

    /** 401/402/403/404 from a provider: our key, billing or model name is wrong, not the caller's request. */
    public static boolean isProviderConfigFault(int status) {
        return status == 401 || status == 402 || status == 403 || status == 404;
    }

    public static ProviderException timeout(String provider, Throwable cause) {
        return new ProviderException(provider, 504, true, "timeout", provider + " timed out", null, cause);
    }

    public static ProviderException connection(String provider, Throwable cause) {
        return new ProviderException(provider, 502, true, "connection_failed",
                provider + " is unreachable: " + cause.getClass().getSimpleName(), null, cause);
    }

    public static ProviderException circuitOpen(String provider) {
        return new ProviderException(provider, 503, true, "circuit_open", provider + " circuit breaker is open", null, null);
    }

    /** The same failure, marked retryable (used when a stream fails before its first chunk). */
    public ProviderException asRetryable() {
        return retryable ? this : new ProviderException(provider, status >= 500 ? status : 502, true, reason,
                getMessage(), retryAfter, this);
    }

    public String provider() {
        return provider;
    }

    public int status() {
        return status;
    }

    public boolean retryable() {
        return retryable;
    }

    public String reason() {
        return reason;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
