package ai.prahari.gateway.web;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import ai.prahari.common.GatewayException;
import ai.prahari.gateway.InvalidParameterException;

/** Renders gateway errors in the OpenAI error envelope, which OpenAI SDKs understand. */
@RestControllerAdvice(assignableTypes = ChatCompletionsController.class)
public class GatewayExceptionHandler {

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> handle(GatewayException e) {
        HttpHeaders headers = new HttpHeaders();
        if (e.retryAfter() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())));
        }
        Map<String, Object> error = new java.util.LinkedHashMap<>();
        error.put("message", e.getMessage());
        error.put("type", e.type());
        error.put("param", e instanceof InvalidParameterException p ? p.param() : null);
        error.put("code", e.code());
        return ResponseEntity.status(e.status()).headers(headers).body(Map.of("error", error));
    }
}
