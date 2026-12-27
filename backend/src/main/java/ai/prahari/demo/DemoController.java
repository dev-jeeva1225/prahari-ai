package ai.prahari.demo;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ai.prahari.common.ClientIpResolver;
import ai.prahari.common.GatewayException;
import ai.prahari.common.PrahariProperties;
import ai.prahari.ratelimit.RateLimiter;

/**
 * Public endpoints behind the live demo page. Every call is limited per IP and globally, runs against the
 * demo tenant, and uses simulated providers unless a real model is explicitly chosen.
 *
 * <p>With {@code prahari.demo.enabled=false} the scenarios answer 404. The model list and the
 * Playground stay, because the dashboard needs them, but only for signed-in users (SecurityConfig).
 */
@RestController
@RequestMapping("/api/v1/demo")
public class DemoController {

    public record PiiInput(@Size(max = 2000) String message) {
    }

    public record PlaygroundInput(@NotBlank @Size(max = 4000) String message, @Size(max = 60) String model,
                                  boolean bypassCache) {
    }

    /** All visitors together: caps database growth even if per-IP limits are evaded. */
    static final int GLOBAL_PER_MINUTE = 120;

    private final DemoScenarios scenarios;
    private final RateLimiter rateLimiter;
    private final ClientIpResolver clientIp;
    private final PrahariProperties props;

    public DemoController(DemoScenarios scenarios, RateLimiter rateLimiter, ClientIpResolver clientIp,
                          PrahariProperties props) {
        this.scenarios = scenarios;
        this.rateLimiter = rateLimiter;
        this.clientIp = clientIp;
        this.props = props;
    }

    @GetMapping("/models")
    public List<DemoScenarios.DemoModel> models() {
        return scenarios.models();
    }

    @PostMapping("/scenarios/cache/run")
    public DemoScenarios.Trace cache(HttpServletRequest request) {
        scenarioLimit(request);
        return scenarios.runCache();
    }

    @PostMapping("/scenarios/pii/run")
    public DemoScenarios.Trace pii(HttpServletRequest request, @Valid @RequestBody(required = false) PiiInput body) {
        scenarioLimit(request);
        return scenarios.runPii(body != null ? body.message() : null);
    }

    @PostMapping("/scenarios/outage/run")
    public DemoScenarios.Trace outage(HttpServletRequest request) {
        scenarioLimit(request);
        return scenarios.runOutage();
    }

    @PostMapping("/playground")
    public DemoScenarios.Step playground(HttpServletRequest request, @Valid @RequestBody PlaygroundInput body) {
        limit(request, 20);
        return scenarios.playground(body.message(), body.model(), body.bypassCache());
    }

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> error(GatewayException e) {
        var builder = ResponseEntity.status(e.status());
        if (e.retryAfter() != null) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())));
        }
        return builder.body(Map.of("title", e.getMessage(), "code", e.code()));
    }

    private void scenarioLimit(HttpServletRequest request) {
        if (!props.demo().enabled()) {
            throw new GatewayException(404, "invalid_request_error", "demo_disabled",
                    "The live demo is turned off on this server.");
        }
        limit(request, 6);
    }

    private void limit(HttpServletRequest request, int perMinute) {
        rateLimiter.tryAcquire("demo-ip:" + clientIp.resolve(request), perMinute, 1)
                .or(() -> rateLimiter.tryAcquire("demo-global", GLOBAL_PER_MINUTE, 1))
                .ifPresent(wait -> {
                    // Visitors have no API key, so the generic "for this API key" message would confuse them.
                    throw new GatewayException(429, "rate_limit_error", "rate_limit_exceeded",
                            "Too many demo runs right now. Try again in " + Math.max(1, wait.toSeconds()) + "s.", wait);
                });
    }
}
