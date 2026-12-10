package ai.prahari.gateway.web;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import ai.prahari.common.GatewayException;
import ai.prahari.gateway.InvalidParameterException;
import jakarta.servlet.http.HttpServletResponse;

/** Renders gateway errors in the OpenAI error envelope, which OpenAI SDKs understand. */
@RestControllerAdvice(assignableTypes = ChatCompletionsController.class)
public class GatewayExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> handle(GatewayException e) {
        HttpHeaders headers = new HttpHeaders();
        if (e.retryAfter() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())));
        }
        return ResponseEntity.status(e.status()).headers(headers)
                .body(envelope(e.getMessage(), e.type(), e instanceof InvalidParameterException p ? p.param() : null, e.code()));
    }

    /**
     * Anything else that escapes the controller, for example a database error during API-key lookup
     * (which runs before the gateway pipeline and its own error handling). Callers still get the
     * OpenAI envelope; the log holds only the exception class and the request id, never details.
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> unexpected(RuntimeException e, HttpServletResponse response) {
        if (e instanceof ErrorResponse er && er.getStatusCode().is4xxClientError()) {
            HttpStatusCode status = er.getStatusCode();
            return ResponseEntity.status(status)
                    .body(envelope("The request could not be processed.", "invalid_request_error", null, "invalid_request"));
        }
        log.error("Unhandled gateway error for {}: {}", response.getHeader("x-prahari-request-id"), e.getClass().getName());
        if (response.isCommitted()) {
            return null; // a stream already started; nothing more can be written
        }
        return ResponseEntity.status(500)
                .body(envelope("The gateway hit an internal error. Retry later; include x-prahari-request-id if you report it.",
                        "server_error", null, "internal_error"));
    }

    private static Map<String, Object> envelope(String message, String type, String param, String code) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("message", message);
        error.put("type", type);
        error.put("param", param);
        error.put("code", code);
        return Map.of("error", error);
    }
}
