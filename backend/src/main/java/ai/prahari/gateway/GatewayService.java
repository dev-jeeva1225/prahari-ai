package ai.prahari.gateway;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.budget.BudgetService;
import ai.prahari.budget.PricingService;
import ai.prahari.cache.CacheKeys;
import ai.prahari.cache.CachedCompletion;
import ai.prahari.cache.ResponseCache;
import ai.prahari.common.GatewayException;
import ai.prahari.common.Ids;
import ai.prahari.common.Json;
import ai.prahari.common.PrahariProperties;
import ai.prahari.observability.LiveEvents;
import ai.prahari.observability.RequestLogEntry;
import ai.prahari.observability.RequestLogWriter;
import ai.prahari.pii.PiiType;
import ai.prahari.pii.RedactionSession;
import ai.prahari.pii.StreamingRestorer;
import ai.prahari.provider.CallOptions;
import ai.prahari.provider.ProviderException;
import ai.prahari.provider.ProviderStream;
import ai.prahari.provider.RoutingService;
import ai.prahari.provider.Usage;
import ai.prahari.ratelimit.RateLimiter;
import ai.prahari.tenancy.ApiKeyPrincipal;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.Policy;

/**
 * The request pipeline. Every chat completion goes through these stages, in this order:
 *
 * <pre>
 *  1 authenticate   2 validate   3 rate limit   4 PII redact   5 cache lookup (exact, then semantic)
 *  6 budget reserve 7 provider call with fallback   8 budget settle   9 cache store   10 PII restore
 *  11 request log + metrics + live event (async)
 * </pre>
 *
 * Why this order: abuse is rejected before any expensive work; redaction happens before the cache
 * so the cache never holds raw PII; cache hits skip the budget because they cost nothing.
 */
@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);
    private static final int DEFAULT_COMPLETION_ESTIMATE = 512;

    private final ApiKeyService apiKeys;
    private final RateLimiter rateLimiter;
    private final ResponseCache cache;
    private final BudgetService budgets;
    private final PricingService pricing;
    private final RoutingService routing;
    private final RequestLogWriter logWriter;
    private final LiveEvents liveEvents;
    private final MeterRegistry meters;
    private final ObjectMapper mapper;
    private final PrahariProperties props;
    private final Clock clock;

    public GatewayService(ApiKeyService apiKeys, RateLimiter rateLimiter, ResponseCache cache, BudgetService budgets,
                          PricingService pricing, RoutingService routing, RequestLogWriter logWriter,
                          LiveEvents liveEvents, MeterRegistry meters, ObjectMapper mapper, PrahariProperties props,
                          Clock clock) {
        this.apiKeys = apiKeys;
        this.rateLimiter = rateLimiter;
        this.cache = cache;
        this.budgets = budgets;
        this.pricing = pricing;
        this.routing = routing;
        this.logWriter = logWriter;
        this.liveEvents = liveEvents;
        this.meters = meters;
        this.mapper = mapper;
        this.props = props;
        this.clock = clock;
    }

    /**
     * Runs a request. For {@code stream: true} the response is written to {@code sink} and null is
     * returned; otherwise the completed response is returned. Errors before a stream starts are
     * thrown as {@link GatewayException}.
     *
     * @param apiKey           the bearer key, or null when {@code principal} is given
     * @param principal        a pre-authenticated principal (trusted server-side callers only)
     */
    public GatewayResult handle(GatewayContext ctx, String apiKey, ApiKeyPrincipal principal, ObjectNode body,
                                ClientOptions client, StreamSink sink) {
        try {
            ctx.principal = principal != null ? principal : ctx.time("auth", () -> apiKeys.authenticate(apiKey));
            ctx.time("validate", () -> validate(ctx, body));
            if (ctx.stream && sink == null) {
                throw GatewayException.invalidRequest("Streaming is not supported on this endpoint.");
            }
            ctx.time("rate_limit", () -> enforceRateLimits(ctx));
            ctx.time("pii", () -> redact(ctx, client));
            ctx.time("cache", () -> lookupCache(ctx, client));

            if (ctx.lookup != null && ctx.lookup.hit()) {
                return serveFromCache(ctx, sink);
            }
            ctx.time("budget", () -> reserveBudget(ctx));
            return ctx.stream ? callStreaming(ctx, sink) : callNonStreaming(ctx);
        } catch (GatewayException e) {
            ctx.httpStatus = e.status();
            ctx.errorCode = e.code();
            safeRelease(ctx);
            finish(ctx);
            throw e;
        } catch (RuntimeException e) {
            ctx.httpStatus = 500;
            ctx.errorCode = "internal_error";
            safeRelease(ctx);
            finish(ctx);
            log.error("Unexpected gateway error for {}", ctx.requestId, e);
            throw new GatewayException(500, "server_error", "internal_error",
                    "Internal gateway error. Request id: " + ctx.requestId);
        }
    }

    // ---------------------------------------------------------------- stages

    private void validate(GatewayContext ctx, ObjectNode body) {
        String model = Json.text(body, "model");
        if (model == null || model.isBlank()) {
            throw GatewayException.invalidRequest("'model' is required. Available: " + routing.aliases());
        }
        JsonNode messages = body.get("messages");
        if (messages == null || !messages.isArray() || messages.isEmpty()) {
            throw GatewayException.invalidRequest("'messages' must be a non-empty array.");
        }
        if (messages.size() > props.maxMessages()) {
            throw GatewayException.invalidRequest("Too many messages (max " + props.maxMessages() + ").");
        }
        for (JsonNode m : messages) {
            if (!m.isObject() || Json.text(m, "role") == null) {
                throw GatewayException.invalidRequest("Each message needs a 'role'.");
            }
        }
        if (!routing.hasAlias(model)) {
            throw new GatewayException(404, "invalid_request_error", "model_not_found",
                    "Model '" + model + "' does not exist. Available: " + routing.aliases());
        }
        if (!ctx.principal.policy().allowsModel(model)) {
            throw GatewayException.forbidden("model_not_allowed", "This API key may not use model '" + model + "'.");
        }
        ctx.modelAlias = model;
        ctx.stream = Json.bool(body, "stream");
        JsonNode streamOptions = body.get("stream_options");
        ctx.includeUsage = streamOptions != null && Json.bool(streamOptions, "include_usage");
        ctx.request = body.deepCopy();
    }

    private void enforceRateLimits(GatewayContext ctx) {
        if (ctx.overrides.bypassRateLimit()) {
            return;
        }
        Policy policy = ctx.principal.policy();
        String key = ctx.principal.keyId().toString();
        rateLimiter.tryAcquire("rpm:" + key, policy.rpmLimit(), 1)
                .ifPresent(wait -> {
                    throw GatewayException.rateLimited(wait);
                });
        int estimatedTokens = estimatePromptTokens(ctx.request) + estimateCompletionTokens(ctx.request);
        rateLimiter.tryAcquire("tpm:" + key, policy.tpmLimit(), Math.min(estimatedTokens, policy.tpmLimit()))
                .ifPresent(wait -> {
                    throw GatewayException.rateLimited(wait);
                });
    }

    private void redact(GatewayContext ctx, ClientOptions client) {
        Policy policy = ctx.principal.policy();
        Policy.PiiMode mode = stricter(policy.piiMode(), client.piiMode());
        ctx.piiMode = mode;
        Set<PiiType> types = mode == Policy.PiiMode.ALLOW ? Set.of() : policy.piiTypes();
        ctx.redaction = new RedactionSession(types);
        if (types.isEmpty()) {
            ctx.promptRedacted = lastUserText(ctx.request);
            return;
        }
        for (JsonNode message : ctx.request.get("messages")) {
            ObjectNode m = (ObjectNode) message;
            JsonNode content = m.get("content");
            if (content == null) {
                continue;
            }
            if (content.isString()) {
                m.put("content", ctx.redaction.redact(content.stringValue()));
            } else if (content.isArray()) {
                for (JsonNode part : content) {
                    if (part.isObject() && "text".equals(Json.text(part, "type")) && part.get("text") != null) {
                        ((ObjectNode) part).put("text", ctx.redaction.redact(Json.text(part, "text")));
                    }
                }
            }
        }
        ctx.promptRedacted = lastUserText(ctx.request);
        if (mode == Policy.PiiMode.BLOCK && ctx.redaction.hasRedactions()) {
            throw GatewayException.forbidden("pii_blocked",
                    "Request blocked: it contains personal data (" + ctx.redaction.counts().keySet()
                            + ") and this key's policy is BLOCK.");
        }
        ctx.redaction.counts().forEach((type, n) ->
                meters.counter("prahari_redactions_total", "type", type.name()).increment(n));
    }

    private void lookupCache(GatewayContext ctx, ClientOptions client) {
        Policy policy = ctx.principal.policy();
        if (!policy.cacheEnabled()) {
            ctx.cacheBypassReason = "disabled_by_policy";
            return;
        }
        if (client.noStore()) {
            ctx.cacheBypassReason = "no_store_header";
            return;
        }
        String reason = CacheKeys.ineligibilityReason(ctx.request, props.cache().eligibleMaxTemperature());
        if (reason != null) {
            ctx.cacheBypassReason = reason;
            return;
        }
        ctx.cacheKeys = CacheKeys.of(ctx.modelAlias, ctx.request, mapper);
        ctx.lookup = cache.lookup(ctx.principal.tenantId(), policy, ctx.cacheKeys);
    }

    private void reserveBudget(GatewayContext ctx) {
        var target = routing.primaryTarget(ctx.modelAlias).orElseThrow();
        Usage estimate = new Usage(estimatePromptTokens(ctx.request), estimateCompletionTokens(ctx.request), true);
        BigDecimal amount = pricing.costInr(target.provider(), target.model(), estimate);
        ctx.reservation = budgets.reserve(ctx.principal.tenantId(), ctx.principal.keyId(), amount);
    }

    // ---------------------------------------------------------------- cache hit

    private GatewayResult serveFromCache(GatewayContext ctx, StreamSink sink) {
        CachedCompletion cached = ctx.lookup.completion();
        ctx.provider = "cache";
        ctx.upstreamModel = cached.upstreamModel();
        ctx.usage = new Usage(cached.promptTokens(), cached.completionTokens(), false);
        ctx.responseRedacted = cached.content();
        routing.primaryTarget(ctx.modelAlias).ifPresent(t ->
                ctx.savedInr = pricing.costInr(t.provider(), t.model(), ctx.usage));
        String restored = ctx.time("restore", () -> ctx.redaction.restore(cached.content()));
        String id = "chatcmpl-" + ctx.requestId.substring(4);
        long created = clock.instant().getEpochSecond();

        if (ctx.stream) {
            sink.begin(headers(ctx));
            ObjectNode first = chunk(id, created, cached.upstreamModel());
            ObjectNode delta = ((ObjectNode) first.get("choices").get(0)).putObject("delta");
            delta.put("role", "assistant");
            delta.put("content", restored);
            ((ObjectNode) first.get("choices").get(0)).putNull("finish_reason");
            sink.chunk(first);
            ObjectNode last = chunk(id, created, cached.upstreamModel());
            ((ObjectNode) last.get("choices").get(0)).putObject("delta");
            ((ObjectNode) last.get("choices").get(0)).put("finish_reason", cached.finishReason());
            sink.chunk(last);
            if (ctx.includeUsage) {
                ObjectNode usageChunk = chunk(id, created, cached.upstreamModel());
                usageChunk.putArray("choices");
                usageChunk.set("usage", usageJson(ctx.usage));
                sink.chunk(usageChunk);
            }
            sink.done();
            finish(ctx);
            return null;
        }
        ObjectNode response = mapper.createObjectNode();
        response.put("id", id);
        response.put("object", "chat.completion");
        response.put("created", created);
        response.put("model", cached.upstreamModel());
        ObjectNode choice = response.putArray("choices").addObject();
        choice.put("index", 0);
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        message.put("content", restored);
        choice.put("finish_reason", cached.finishReason());
        response.set("usage", usageJson(ctx.usage));
        finish(ctx);
        return new GatewayResult(response, headers(ctx));
    }

    // ---------------------------------------------------------------- provider calls

    private GatewayResult callNonStreaming(GatewayContext ctx) {
        RoutingService.ChatResult result = ctx.time("provider", () ->
                routing.chat(ctx.modelAlias, ctx.request, callOptions(ctx), breakers(ctx), ctx.attempts));
        ctx.provider = result.provider();
        ctx.upstreamModel = result.model();
        ObjectNode body = result.response().body();
        ctx.usage = result.response().usage().total() > 0 ? result.response().usage() : estimateUsage(ctx, body);
        ctx.costInr = pricing.costInr(ctx.provider, ctx.upstreamModel, ctx.usage);
        ctx.time("budget", () -> budgets.settle(ctx.reservation, ctx.costInr));
        ctx.reservation = BudgetService.Reservation.NONE;

        JsonNode choices = body.get("choices");
        JsonNode firstChoice = choices != null && choices.isArray() && !choices.isEmpty() ? choices.get(0) : null;
        JsonNode message = firstChoice != null ? firstChoice.get("message") : null;
        String content = Json.text(message, "content");
        ctx.responseRedacted = content;
        maybeStore(ctx, content, Json.text(firstChoice, "finish_reason"), message != null && message.has("tool_calls"),
                choices != null ? choices.size() : 0);

        ctx.time("restore", () -> {
            if (choices != null) {
                for (JsonNode c : choices) {
                    JsonNode m = c.get("message");
                    if (m instanceof ObjectNode mo && mo.get("content") != null && mo.get("content").isString()) {
                        mo.put("content", ctx.redaction.restore(mo.get("content").stringValue()));
                    }
                }
            }
        });
        finish(ctx);
        return new GatewayResult(body, headers(ctx));
    }

    private GatewayResult callStreaming(GatewayContext ctx, StreamSink sink) {
        RoutingService.StreamResult result = ctx.time("provider", () ->
                routing.stream(ctx.modelAlias, ctx.request, callOptions(ctx), breakers(ctx), ctx.attempts));
        ctx.provider = result.provider();
        ctx.upstreamModel = result.model();
        long streamStart = System.nanoTime();

        Map<Integer, StreamingRestorer> restorers = new HashMap<>();
        Map<Integer, StringBuilder> redactedText = new HashMap<>();
        String finishReason = null;
        boolean toolCalls = false;
        int choiceCount = 0;

        try (ProviderStream stream = result.stream()) {
            sink.begin(headers(ctx));
            ObjectNode chunk = result.firstChunk();
            while (chunk != null) {
                JsonNode choices = chunk.get("choices");
                boolean usageOnly = choices == null || choices.isEmpty();
                if (choices != null) {
                    for (JsonNode c : choices) {
                        int index = Json.intValue(c, "index", 0);
                        choiceCount = Math.max(choiceCount, index + 1);
                        JsonNode delta = c.get("delta");
                        if (delta instanceof ObjectNode d) {
                            if (d.has("tool_calls")) {
                                toolCalls = true;
                            }
                            String text = Json.text(d, "content");
                            StreamingRestorer restorer = restorers.computeIfAbsent(index, i -> ctx.redaction.streamingRestorer());
                            if (text != null) {
                                redactedText.computeIfAbsent(index, i -> new StringBuilder()).append(text);
                                d.put("content", restorer.push(text));
                            }
                            String fr = Json.text(c, "finish_reason");
                            if (fr != null) {
                                String rest = restorer.flush();
                                if (!rest.isEmpty()) {
                                    String current = Json.text(d, "content");
                                    d.put("content", (current == null ? "" : current) + rest);
                                }
                                if (index == 0) {
                                    finishReason = fr;
                                }
                            }
                        }
                    }
                }
                // Forward usage chunks only if the caller asked for them; we always request them upstream.
                if (!usageOnly || ctx.includeUsage) {
                    sink.chunk(chunk);
                }
                chunk = stream.next();
            }
            // Anything still held back (stream ended without a finish_reason) is emitted now.
            for (var entry : restorers.entrySet()) {
                String rest = entry.getValue().flush();
                if (!rest.isEmpty()) {
                    ObjectNode tail = chunk("chatcmpl-" + ctx.requestId.substring(4), clock.instant().getEpochSecond(), ctx.upstreamModel);
                    ObjectNode c = (ObjectNode) tail.get("choices").get(0);
                    c.put("index", entry.getKey());
                    c.putObject("delta").put("content", rest);
                    c.putNull("finish_reason");
                    sink.chunk(tail);
                }
            }
            sink.done();
            ctx.usage = stream.usage() != null ? stream.usage()
                    : new Usage(estimatePromptTokens(ctx.request),
                            Usage.estimateTokens(redactedText.getOrDefault(0, new StringBuilder()).toString()), true);
        } catch (ProviderException e) {
            // Mid-stream failure: the response is already committed, so report it in-band.
            ctx.httpStatus = 502;
            ctx.errorCode = e.reason();
            try {
                sink.error("upstream_error", e.reason(), e.getMessage());
                sink.done();
            } catch (ClientDisconnectedException ignored) {
                // nobody left to tell
            }
            ctx.usage = new Usage(estimatePromptTokens(ctx.request),
                    Usage.estimateTokens(redactedText.getOrDefault(0, new StringBuilder()).toString()), true);
        } catch (ClientDisconnectedException e) {
            // The caller went away; the upstream stream is closed by try-with-resources. Charge what was generated.
            ctx.httpStatus = 499;
            ctx.errorCode = "client_disconnected";
            ctx.usage = new Usage(estimatePromptTokens(ctx.request),
                    Usage.estimateTokens(redactedText.getOrDefault(0, new StringBuilder()).toString()), true);
        } finally {
            ctx.stageMillis.merge("stream", (System.nanoTime() - streamStart) / 1_000_000.0, Double::sum);
        }

        ctx.costInr = pricing.costInr(ctx.provider, ctx.upstreamModel, ctx.usage);
        ctx.time("budget", () -> budgets.settle(ctx.reservation, ctx.costInr));
        ctx.reservation = BudgetService.Reservation.NONE;
        String content = redactedText.containsKey(0) ? redactedText.get(0).toString() : null;
        ctx.responseRedacted = content;
        if (ctx.errorCode == null) {
            maybeStore(ctx, content, finishReason, toolCalls, choiceCount);
        }
        finish(ctx);
        return null;
    }

    private void maybeStore(GatewayContext ctx, String content, String finishReason, boolean toolCalls, int choices) {
        if (ctx.cacheKeys == null || ctx.lookup == null || content == null || toolCalls || choices != 1
                || !"stop".equals(finishReason)) {
            return;
        }
        ctx.time("cache_store", () -> {
            try {
                cache.store(ctx.principal.tenantId(), ctx.principal.keyId(), ctx.principal.policy(), ctx.modelAlias,
                        ctx.cacheKeys, ctx.lookup, new CachedCompletion(content, finishReason,
                                ctx.usage.promptTokens(), ctx.usage.completionTokens(), ctx.upstreamModel));
            } catch (RuntimeException e) {
                // A cache write failure must never fail the request.
                log.warn("Cache store failed for {}: {}", ctx.requestId, e.toString());
            }
        });
    }

    // ---------------------------------------------------------------- completion

    private void finish(GatewayContext ctx) {
        long latency = ctx.elapsedMillis();
        String status = ctx.httpStatus < 400 && ctx.errorCode == null ? "success" : "error";
        String cacheOutcome = ctx.cacheOutcome();
        String alias = ctx.modelAlias != null ? ctx.modelAlias : "unknown";

        Timer.builder("prahari_request_duration")
                .tag("model", alias).tag("status", status).tag("cache", cacheOutcome)
                .publishPercentileHistogram()
                .register(meters)
                .record(Duration.ofMillis(latency));
        meters.counter("prahari_requests_total", "model", alias, "status", status, "cache", cacheOutcome,
                "provider", ctx.provider != null ? ctx.provider : "none").increment();
        ctx.stageMillis.forEach((stage, ms) ->
                DistributionSummary.builder("prahari_stage_duration_ms").tag("stage", stage)
                        .publishPercentiles(0.5, 0.95, 0.99).register(meters).record(ms));
        meters.counter("prahari_cost_inr_total", "model", alias).increment(ctx.costInr.doubleValue());
        meters.counter("prahari_saved_inr_total", "model", alias).increment(ctx.savedInr.doubleValue());
        if (ctx.attempts.size() > 1 && "success".equals(ctx.attempts.getLast().outcome())) {
            meters.counter("prahari_fallbacks_total", "from", ctx.attempts.getFirst().provider(),
                    "to", ctx.attempts.getLast().provider()).increment();
        }
        meters.counter("prahari_tokens_total", "direction", "prompt").increment(ctx.usage.promptTokens());
        meters.counter("prahari_tokens_total", "direction", "completion").increment(ctx.usage.completionTokens());

        if (ctx.principal == null) {
            return; // unauthenticated: no tenant to log against
        }
        Map<String, Integer> redactions = new LinkedHashMap<>();
        if (ctx.redaction != null) {
            Map<PiiType, Integer> counts = new EnumMap<>(PiiType.class);
            counts.putAll(ctx.redaction.counts());
            counts.forEach((t, n) -> redactions.put(t.name(), n));
        }
        boolean storeContent = ctx.principal.policy().storeContent();
        RequestLogEntry entry = new RequestLogEntry(
                Ids.newId(), ctx.principal.tenantId(), ctx.principal.keyId(), ctx.principal.keyPrefix(), ctx.requestId,
                alias, ctx.provider, ctx.upstreamModel, status, ctx.httpStatus, ctx.errorCode, cacheOutcome,
                ctx.lookup != null ? ctx.lookup.similarity() : null,
                ctx.usage.promptTokens(), ctx.usage.completionTokens(), ctx.costInr, ctx.savedInr, redactions,
                List.copyOf(ctx.attempts), roundTimings(ctx.stageMillis), latency, ctx.stream,
                storeContent ? ctx.promptRedacted : null, storeContent ? ctx.responseRedacted : null,
                clock.instant());
        logWriter.submit(entry);
        liveEvents.publish(ctx.principal.tenantId(), entry);
    }

    private static Map<String, Double> roundTimings(Map<String, Double> timings) {
        Map<String, Double> out = new LinkedHashMap<>();
        timings.forEach((k, v) -> out.put(k, Math.round(v * 100.0) / 100.0));
        return out;
    }

    private void safeRelease(GatewayContext ctx) {
        try {
            budgets.release(ctx.reservation);
            ctx.reservation = BudgetService.Reservation.NONE;
        } catch (RuntimeException e) {
            log.warn("Failed to release budget hold for {}: {}", ctx.requestId, e.toString());
        }
    }

    Map<String, String> headers(GatewayContext ctx) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("x-prahari-request-id", ctx.requestId);
        h.put("x-prahari-cache", ctx.cacheOutcome());
        if (ctx.lookup != null && ctx.lookup.similarity() != null) {
            h.put("x-prahari-cache-similarity", String.format("%.4f", ctx.lookup.similarity()));
        }
        if (ctx.provider != null) {
            h.put("x-prahari-provider", ctx.provider);
        }
        h.put("x-prahari-redactions", String.valueOf(ctx.redaction != null ? ctx.redaction.totalCount() : 0));
        if (ctx.redaction != null && ctx.redaction.totalCount() > 0) {
            // Types and counts only, never values: e.g. "AADHAAR=1,PAN=1".
            h.put("x-prahari-redaction-types", ctx.redaction.counts().entrySet().stream()
                    .map(e -> e.getKey().name() + "=" + e.getValue())
                    .collect(java.util.stream.Collectors.joining(",")));
        }
        if (!ctx.stream) {
            h.put("x-prahari-cost-inr", ctx.costInr.stripTrailingZeros().toPlainString());
        }
        long fallbacks = ctx.attempts.stream().filter(a -> !"success".equals(a.outcome())).count();
        if (fallbacks > 0) {
            h.put("x-prahari-fallbacks", String.valueOf(fallbacks));
        }
        return h;
    }

    // ---------------------------------------------------------------- helpers

    private CallOptions callOptions(GatewayContext ctx) {
        return new CallOptions(Duration.ofSeconds(60), ctx.overrides.faultPlan());
    }

    private CircuitBreakerRegistry breakers(GatewayContext ctx) {
        return ctx.overrides.breakers() != null ? ctx.overrides.breakers() : routing.sharedBreakers();
    }

    private ObjectNode chunk(String id, long created, String model) {
        ObjectNode chunk = mapper.createObjectNode();
        chunk.put("id", id);
        chunk.put("object", "chat.completion.chunk");
        chunk.put("created", created);
        chunk.put("model", model);
        ArrayNode choices = chunk.putArray("choices");
        choices.addObject().put("index", 0);
        return chunk;
    }

    private ObjectNode usageJson(Usage usage) {
        ObjectNode u = mapper.createObjectNode();
        u.put("prompt_tokens", usage.promptTokens());
        u.put("completion_tokens", usage.completionTokens());
        u.put("total_tokens", usage.total());
        return u;
    }

    private Usage estimateUsage(GatewayContext ctx, ObjectNode body) {
        JsonNode choices = body.get("choices");
        String text = choices != null && !choices.isEmpty() ? Json.text(choices.get(0).get("message"), "content") : null;
        return new Usage(estimatePromptTokens(ctx.request), Usage.estimateTokens(text), true);
    }

    static int estimatePromptTokens(ObjectNode request) {
        int total = 0;
        for (JsonNode m : request.get("messages")) {
            total += 4 + Usage.estimateTokens(CacheKeysAccess.content(m));
        }
        return total;
    }

    static int estimateCompletionTokens(ObjectNode request) {
        int max = Json.intValue(request, "max_completion_tokens", Json.intValue(request, "max_tokens", -1));
        return max > 0 ? max : DEFAULT_COMPLETION_ESTIMATE;
    }

    private static String lastUserText(ObjectNode request) {
        JsonNode messages = request.get("messages");
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(Json.text(messages.get(i), "role"))) {
                return CacheKeysAccess.content(messages.get(i));
            }
        }
        return null;
    }

    private static Policy.PiiMode stricter(Policy.PiiMode policy, Policy.PiiMode requested) {
        return requested == null ? policy : strictest(policy, requested);
    }

    /** Strictness order: ALLOW < REDACT < BLOCK. */
    private static Policy.PiiMode strictest(Policy.PiiMode a, Policy.PiiMode b) {
        return rank(a) >= rank(b) ? a : b;
    }

    private static int rank(Policy.PiiMode m) {
        return switch (m) {
            case ALLOW -> 0;
            case REDACT -> 1;
            case BLOCK -> 2;
        };
    }

    /** Small bridge so the gateway reuses the cache module's content extraction. */
    private static final class CacheKeysAccess {
        static String content(JsonNode message) {
            JsonNode content = message.get("content");
            if (content == null || content.isNull()) {
                return "";
            }
            if (content.isString()) {
                return content.stringValue();
            }
            List<String> parts = new ArrayList<>();
            if (content.isArray()) {
                for (JsonNode p : content) {
                    String t = Json.text(p, "text");
                    if (t != null) {
                        parts.add(t);
                    }
                }
            }
            return String.join("\n", parts);
        }
    }
}
