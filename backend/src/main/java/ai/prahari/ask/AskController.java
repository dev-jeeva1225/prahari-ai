package ai.prahari.ask;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ai.prahari.common.ClientIpResolver;
import ai.prahari.common.GatewayException;
import ai.prahari.ratelimit.RateLimiter;

/**
 * Public endpoints of Ask Prahari on the docs page. No login: every call is limited per IP and
 * globally, and written answers also share a daily quota.
 */
@RestController
@RequestMapping("/api/v1/ask")
@ConditionalOnProperty(name = "prahari.ask.enabled", havingValue = "true")
public class AskController {

    public record AskInput(@NotBlank @Size(max = 300) String question) {
    }

    public record StatusView(int chunks, int embedded, boolean answers) {
    }

    static final int SEARCHES_PER_MINUTE = 30;
    static final int ANSWERS_PER_MINUTE = 6;
    /** All visitors together. */
    static final int GLOBAL_PER_MINUTE = 300;

    private final AskService ask;
    private final RateLimiter rateLimiter;
    private final ClientIpResolver clientIp;

    public AskController(AskService ask, RateLimiter rateLimiter, ClientIpResolver clientIp) {
        this.ask = ask;
        this.rateLimiter = rateLimiter;
        this.clientIp = clientIp;
    }

    @GetMapping("/status")
    public StatusView status() {
        DocsIndex.Status s = ask.status();
        return new StatusView(s.chunks(), s.embedded(), ask.answersAvailable());
    }

    @GetMapping("/search")
    public AskService.SearchResults search(HttpServletRequest request,
                                           @RequestParam("q") @NotBlank @Size(max = 300) String question) {
        limit(request, "ask-search-ip:", SEARCHES_PER_MINUTE);
        return ask.search(question.strip());
    }

    @PostMapping
    public AskService.Answer answer(HttpServletRequest request, @Valid @RequestBody AskInput body) {
        limit(request, "ask-answer-ip:", ANSWERS_PER_MINUTE);
        return ask.answer(body.question().strip());
    }

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> error(GatewayException e) {
        var builder = ResponseEntity.status(e.status());
        if (e.retryAfter() != null) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())));
        }
        return builder.body(Map.of("title", e.getMessage(), "code", e.code()));
    }

    private void limit(HttpServletRequest request, String bucket, int perMinute) {
        rateLimiter.tryAcquire(bucket + clientIp.resolve(request), perMinute, 1)
                .or(() -> rateLimiter.tryAcquire("ask-global", GLOBAL_PER_MINUTE, 1))
                .ifPresent(wait -> {
                    throw new GatewayException(429, "rate_limit_error", "rate_limit_exceeded",
                            "Too many questions right now. Try again in " + Math.max(1, wait.toSeconds()) + "s.", wait);
                });
    }
}
