package ai.prahari.demo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.GatewayException;
import ai.prahari.common.Ids;
import ai.prahari.common.Json;
import ai.prahari.common.PrahariProperties;
import ai.prahari.gateway.ClientOptions;
import ai.prahari.gateway.GatewayContext;
import ai.prahari.gateway.GatewayResult;
import ai.prahari.gateway.GatewayService;
import ai.prahari.provider.Attempt;
import ai.prahari.provider.FaultPlan;
import ai.prahari.provider.ProviderRegistry;
import ai.prahari.provider.RoutingService;
import ai.prahari.ratelimit.RateLimiter;
import ai.prahari.tenancy.ApiKeyPrincipal;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.TenantBootstrap;

/**
 * Scripted scenarios for the live demo. Each runs real requests through the real pipeline
 * (as the demo tenant's key) and returns a step-by-step trace for the UI.
 */
@Service
public class DemoScenarios {

    public record Step(String label, String prompt, String providerSaw, String providerReplied, String userSaw,
                       String cacheOutcome, Double similarity, String comparedWith, long latencyMs, String provider,
                       List<Attempt> attempts, Map<String, Integer> redactions, String costInr, String savedInr,
                       String requestId, String note) {
    }

    public record Trace(String scenario, String summary, List<Step> steps) {
    }

    public record DemoModel(String id, boolean real) {
    }

    private static final String SIM_ALIAS = "prahari/fast";

    private final GatewayService gateway;
    private final ApiKeyService apiKeys;
    private final TenantBootstrap bootstrap;
    private final ProviderRegistry registry;
    private final RoutingService routing;
    private final RateLimiter rateLimiter;
    private final ObjectMapper mapper;
    private final PrahariProperties props;

    public DemoScenarios(GatewayService gateway, ApiKeyService apiKeys, TenantBootstrap bootstrap,
                         ProviderRegistry registry, RoutingService routing, RateLimiter rateLimiter,
                         ObjectMapper mapper, PrahariProperties props) {
        this.gateway = gateway;
        this.apiKeys = apiKeys;
        this.bootstrap = bootstrap;
        this.registry = registry;
        this.routing = routing;
        this.rateLimiter = rateLimiter;
        this.mapper = mapper;
        this.props = props;
    }

    public List<DemoModel> models() {
        return routing.aliases().stream().map(a -> new DemoModel(a, isReal(a))).toList();
    }

    /** Ask, ask again, paraphrase, then change only the amount: miss, exact hit, semantic hit, guard refusal. */
    public Trace runCache() {
        String session = "Demo session " + UUID.randomUUID(); // fresh cache scope per run, so step 1 is a real miss
        List<Step> steps = new ArrayList<>();
        steps.add(run("First question: goes to the provider", session, "How do I reset my password?",
                SIM_ALIAS, ClientOptions.DEFAULT, GatewayContext.Overrides.NONE,
                "Nothing cached yet, so the gateway calls the provider and stores the answer."));
        steps.add(run("Same question again: exact cache hit", session, "How do I reset my password?",
                SIM_ALIAS, ClientOptions.DEFAULT, GatewayContext.Overrides.NONE,
                "Identical request: answered from cache without a provider call."));
        steps.add(run("Reworded question: semantic cache hit", session, "how do I reset my password",
                SIM_ALIAS, ClientOptions.DEFAULT, GatewayContext.Overrides.NONE,
                "Different wording, same meaning and same details: served from the semantic cache."));
        steps.add(run("Transfer request", session, "Please transfer ₹500 to Ravi today",
                SIM_ALIAS, ClientOptions.DEFAULT, GatewayContext.Overrides.NONE,
                "A new request; the answer is cached for later."));
        steps.add(run("Same sentence, different amount: entity guard refuses", session, "Please transfer ₹5000 to Ravi today",
                SIM_ALIAS, ClientOptions.DEFAULT, GatewayContext.Overrides.NONE,
                "Almost identical text, but the amount differs. A plain semantic cache would return the ₹500 answer; "
                        + "Prahari's entity guard refuses the hit and asks the provider."));
        long saved = steps.stream().filter(s -> s.cacheOutcome().equals("exact") || s.cacheOutcome().equals("semantic")).count();
        return new Trace("cache", saved + " of " + steps.size() + " requests were answered from cache; "
                + "the risky near-duplicate was refused.", steps);
    }

    /** Sends a message containing Indian personal data and shows both sides of the redaction. */
    public Trace runPii(String message) {
        String text = message != null && !message.isBlank() ? message
                : "Please update my KYC. Aadhaar 2345 6789 0124, PAN ABCPE1234F, phone +91 98765 43210, "
                + "refund to UPI ravi.kumar@okaxis.";
        Step step = run("Message with personal data", "Demo session " + UUID.randomUUID(), text, SIM_ALIAS,
                new ClientOptions(true, null), GatewayContext.Overrides.NONE,
                "The provider only ever sees placeholders. The caller sees the real values restored.");
        int total = step.redactions().values().stream().mapToInt(Integer::intValue).sum();
        return new Trace("pii", total + " personal data values were masked before leaving the gateway.", List.of(step));
    }

    /** Fails the primary provider for this run only, and shows fallback and the circuit breaker opening. */
    public Trace runOutage() {
        CircuitBreakerRegistry breakers = RoutingService.newBreakerRegistry(); // isolated from real traffic and other visitors
        FaultPlan fault = new FaultPlan(Set.of(ProviderRegistry.SIMULATED_PRIMARY), 503);
        GatewayContext.Overrides overrides = new GatewayContext.Overrides(fault, breakers, true);
        List<Step> steps = new ArrayList<>();
        String session = "Demo session " + UUID.randomUUID();
        for (int i = 1; i <= 6; i++) {
            Step s = run("Request " + i + " during the outage", session, "What are your support hours? (" + i + ")",
                    SIM_ALIAS, new ClientOptions(true, null), overrides, null);
            String state = breakers.circuitBreaker(ProviderRegistry.SIMULATED_PRIMARY).getState().name();
            boolean skipped = s.attempts().stream().anyMatch(a -> "skipped".equals(a.outcome()));
            String note = skipped
                    ? "Circuit is " + state + ": the failing provider is skipped without a network call."
                    : "Primary failed with 503; the gateway retried on the fallback. Circuit: " + state + ".";
            steps.add(withNote(s, note));
        }
        return new Trace("outage", "All 6 requests succeeded although the primary provider was down; "
                + "after 5 failures the circuit opened and stopped calling it.", steps);
    }

    public Step playground(String message, String model, boolean bypassCache) {
        String alias = model == null || model.isBlank() ? SIM_ALIAS : model;
        if (!routing.hasAlias(alias)) {
            throw GatewayException.invalidRequest("Unknown model " + alias);
        }
        if (isReal(alias)) {
            double cap = props.demo().realCallsPerDay();
            rateLimiter.tryAcquire("demo-real-calls", cap, cap / 86_400.0, 1)
                    .ifPresent(wait -> {
                        throw new GatewayException(429, "rate_limit_error", "demo_quota_exhausted",
                                "Today's free real-model demo quota is used up. Simulated models are unlimited.", wait);
                    });
        }
        return run("Playground", null, message, alias, new ClientOptions(bypassCache, null),
                GatewayContext.Overrides.NONE, null);
    }

    // ------------------------------------------------------------------------------------------

    private Step run(String label, String systemPrompt, String userMessage, String alias, ClientOptions client,
                     GatewayContext.Overrides overrides, String note) {
        ApiKeyPrincipal principal = demoPrincipal();
        ObjectNode body = mapper.createObjectNode();
        body.put("model", alias);
        var messages = body.putArray("messages");
        if (systemPrompt != null) {
            messages.addObject().put("role", "system").put("content", systemPrompt);
        }
        messages.addObject().put("role", "user").put("content", userMessage);
        body.put("temperature", 0);

        GatewayContext ctx = new GatewayContext(Ids.newRequestId(),
                new GatewayContext.Overrides(overrides.faultPlan(), overrides.breakers(), true));
        long start = System.nanoTime();
        GatewayResult result = gateway.handle(ctx, null, principal, body, client, null);
        long latency = (System.nanoTime() - start) / 1_000_000;

        JsonNode choice = result.body().path("choices").path(0);
        if (choice.isMissingNode()) {
            throw new GatewayException(502, "upstream_error", "bad_response", "The model provider sent no answer. Try again.");
        }
        String userSaw = Json.text(choice.get("message"), "content");
        var lookup = ctx.lookup();
        String compared = lookup == null ? null
                : lookup.outcome().name().equals("GUARD_BLOCKED") ? lookup.blockedPrompt() : lookup.matchedPrompt();
        if (compared != null && systemPrompt == null) {
            // The playground shares one cache scope across visitors: never show another visitor's text.
            compared = "an earlier cached request";
        }
        Map<String, Integer> redactions = new java.util.LinkedHashMap<>();
        ctx.redaction().counts().forEach((t, n) -> redactions.put(t.name(), n));
        return new Step(label, userMessage, ctx.promptRedacted(), ctx.responseRedacted(), userSaw, ctx.cacheOutcome(),
                lookup != null ? lookup.similarity() : null, compared, latency, ctx.provider(),
                List.copyOf(ctx.attempts()), redactions, ctx.costInr().toPlainString(), ctx.savedInr().toPlainString(),
                ctx.requestId(), note);
    }

    private static Step withNote(Step s, String note) {
        return new Step(s.label(), s.prompt(), s.providerSaw(), s.providerReplied(), s.userSaw(), s.cacheOutcome(),
                s.similarity(), s.comparedWith(), s.latencyMs(), s.provider(), s.attempts(), s.redactions(),
                s.costInr(), s.savedInr(), s.requestId(), note);
    }

    private ApiKeyPrincipal demoPrincipal() {
        var demo = bootstrap.demo();
        return bootstrap.builtInKeyId(TenantBootstrap.DEMO_KEY_NAME)
                .flatMap(id -> apiKeys.principalFor(demo.tenantId(), id))
                .orElseThrow(() -> new IllegalStateException("Demo key is missing or revoked"));
    }

    private boolean isReal(String alias) {
        return registry.hasRealProvider(alias);
    }
}
