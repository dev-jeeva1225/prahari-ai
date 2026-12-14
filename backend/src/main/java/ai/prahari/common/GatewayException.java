package ai.prahari.common;

import java.time.Duration;

/**
 * An error returned to gateway callers in the OpenAI error envelope:
 * {@code {"error": {"message", "type", "code"}}}. OpenAI SDKs parse this shape natively.
 */
public class GatewayException extends RuntimeException {

    private final int status;
    private final String type;
    private final String code;
    private final Duration retryAfter;

    public GatewayException(int status, String type, String code, String message) {
        this(status, type, code, message, null);
    }

    public GatewayException(int status, String type, String code, String message, Duration retryAfter) {
        super(message);
        this.status = status;
        this.type = type;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public static GatewayException invalidRequest(String message) {
        return new GatewayException(400, "invalid_request_error", "invalid_request", message);
    }

    public static GatewayException unauthorized(String message) {
        return new GatewayException(401, "authentication_error", "invalid_api_key", message);
    }

    public static GatewayException forbidden(String code, String message) {
        return new GatewayException(403, "permission_error", code, message);
    }

    public static GatewayException rateLimited(Duration retryAfter) {
        return new GatewayException(429, "rate_limit_error", "rate_limit_exceeded",
                "Rate limit exceeded for this API key. Retry after " + Math.max(1, retryAfter.toSeconds()) + "s.",
                retryAfter);
    }

    public static GatewayException budgetExhausted(String period) {
        return new GatewayException(429, "insufficient_quota", "insufficient_quota",
                "The " + period + " budget for this API key is exhausted.");
    }

    /** A dependency the request needs is not ready; the client may retry after {@code retryAfter}. */
    public static GatewayException serviceUnavailable(String code, String message, Duration retryAfter) {
        return new GatewayException(503, "server_error", code, message, retryAfter);
    }

    public int status() {
        return status;
    }

    public String type() {
        return type;
    }

    public String code() {
        return code;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
