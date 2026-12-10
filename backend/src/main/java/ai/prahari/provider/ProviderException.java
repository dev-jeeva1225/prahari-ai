package ai.prahari.provider;

import java.time.Duration;

/**
 * A failed upstream call, classified once so routing can decide whether to fall back.
 * Retryable: connection failures, timeouts, 408, 429, and 5xx. Everything else (400, 401,
 * 403, 404, content policy) is the caller's problem and is returned without fallback.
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
        boolean retryable = status == 408 || status == 429 || status >= 500;
        String reason = switch (status) {
            case 408 -> "timeout";
            case 429 -> "rate_limited";
            default -> status >= 500 ? "upstream_error" : "rejected";
        };
        return new ProviderException(provider, status, retryable, reason, message, retryAfter, null);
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
