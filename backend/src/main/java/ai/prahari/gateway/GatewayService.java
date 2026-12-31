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
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
import ai.prahari.guard.OutputGuard;
import ai.prahari.guard.OutputRules;
import ai.prahari.guard.StreamingOutputGuard;
import ai.prahari.observability.LiveEvents;
import ai.prahari.observability.RequestLogEntry;
import ai.prahari.observability.RequestLogWriter;
import ai.prahari.pii.NameDetectionUnavailableException;
import ai.prahari.pii.NameFinder;
import ai.prahari.pii.PiiDetector;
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
 *  6 budget reserve 7 provider call with fallback   8 budget settle   9 cache store   10 output guard
 *  11 PII restore   12 request log + metrics + live event (async)
 * </pre>
 *
 * Why this order: abuse is rejected before any expensive work; redaction happens before the cache
 * so the cache never holds raw PII; cache hits skip the budget because they cost nothing. The output
 * guard runs on the reply after the cache store and before restore: the cache keeps the provider's
 * text, because keys with different policies in one tenant share entries, and the guard never sees
 * the caller's own restored values.
 */
@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);
    private static final int DEFAULT_COMPLETION_ESTIMATE = 512;
    /** The name model loads in about 40 s after a restart; a retry after this long usually succeeds. */
    private static final Duration NAMES_RETRY_AFTER = Duration.ofSeconds(15);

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
    private final NameFinder names;
    private final Clock clock;
    private final Duration providerTimeout;
    private final Duration streamIdleTimeout;
    private final Duration maxStreamDuration;

    public GatewayService(ApiKeyService apiKeys, RateLimiter rateLimiter, ResponseCache cache, BudgetService budgets,
                          PricingService pricing, RoutingService routing, RequestLogWriter logWriter,
                          LiveEvents liveEvents, MeterRegistry meters, ObjectMapper mapper, PrahariProperties props,
                          NameFinder names, Clock clock,
                          @Value("${prahari.timeouts.provider:60s}") Duration providerTimeout,
                          @Value("${prahari.timeouts.stream-idle:30s}") Duration streamIdleTimeout,
                          @Value("${prahari.timeouts.stream-max:5m}") Duration maxStreamDuration) {
        this.providerTimeout = providerTimeout;
        this.streamIdleTimeout = streamIdleTimeout;
        this.maxStreamDuration = maxStreamDuration;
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
        this.names = names;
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
            ctx.showRedacted = client.showRedacted();
            ctx.time("pii", () -> redact(ctx, client));
            ctx.time("cache", () -> lookupCache(ctx, client));

            if (ctx.lookup != null && ctx.lookup.hit()) {
                return serveFromCache(ctx, sink);
            }
            ctx.time("budget", () -> reserveBudget(ctx));
            return ctx.stream ? callStreaming(ctx, sink) : callNonStreaming(ctx);
        } catch (ClientDisconnectedException e) {
            // The caller left; nothing to report to them.
            ctx.httpStatus = 499;
            ctx.errorCode = "client_disconnected";
            safeRelease(ctx);
            finish(ctx);
            return null;
        } catch (GatewayException e) {
            ctx.httpStatus = e.status();
            ctx.errorCode = e.code();
            safeRelease(ctx);
            finish(ctx);
            if (ctx.committed) {
                reportInBand(sink, e.type(), e.code(), e.getMessage());
                return null;
            }
            throw e;
        } catch (RuntimeException e) {
            ctx.httpStatus = 500;
            ctx.errorCode = "internal_error";
            safeRelease(ctx);
            finish(ctx);
            log.error("Unexpected gateway error for {}", ctx.requestId, e);
            String message = "Internal gateway error. Request id: " + ctx.requestId;
            if (ctx.committed) {
                // Headers are sent: a JSON error response is no longer possible.
                reportInBand(sink, "server_error", "internal_error", message);
                return null;
            }
            throw new GatewayException(500, "server_error", "internal_error", message);
        }
    }

    private static void reportInBand(StreamSink sink, String type, String code, String message) {
        try {
            sink.error(type, code, message);
            sink.done();
        } catch (RuntimeException ignored) {
            // the caller is gone or the stream is broken; nothing more to do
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
            requireReadableContent(m.get("content"));
        }
        JsonNode n = body.get("n");
        if (n != null && !n.isNull() && !(n.isIntegralNumber() && n.canConvertToInt() && n.intValue() == 1)) {
            // Several choices multiply the cost past the budget hold, and only one choice can be cached.
            throw new InvalidParameterException("n", "Only n=1 is supported.");
        }
        requireTokenLimit(body, "max_tokens");
        requireTokenLimit(body, "max_completion_tokens");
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

    /** Only shapes the redaction can read may pass: a string, null, or an array of objects. */
    private static void requireReadableContent(JsonNode content) {
        if (content == null || content.isNull() || content.isString()) {
            return;
        }
        boolean parts = content.isArray();
        for (JsonNode part : content) {
            JsonNode text = part.get("text");
            parts &= part.isObject() && (text == null || text.isNull() || text.isString());
        }
        if (!parts) {
            throw new InvalidParameterException("messages", "'content' must be a string or an array of content parts.");
        }
    }

    private static void requireTokenLimit(ObjectNode body, String field) {
        JsonNode v = body.get(field);
        if (v != null && !v.isNull() && !(v.isIntegralNumber() && v.canConvertToInt() && v.intValue() > 0)) {
            throw new InvalidParameterException(field, "'" + field + "' must be a positive integer.");
        }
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
        // As long: a very large max_tokens must not overflow into a negative cost, which would refill the bucket.
        long estimatedTokens = (long) estimatePromptTokens(ctx.request) + estimateCompletionTokens(ctx.request);
        rateLimiter.tryAcquire("tpm:" + key, policy.tpmLimit(), (int) Math.min(estimatedTokens, policy.tpmLimit()))
                .ifPresent(wait -> {
                    throw GatewayException.rateLimited(wait);
                });
    }

    private void redact(GatewayContext ctx, ClientOptions client) {
        Policy policy = ctx.principal.policy();
        Policy.PiiMode mode = stricter(policy.piiMode(), client.piiMode());
        ctx.piiMode = mode;
        Set<PiiType> types = mode == Policy.PiiMode.ALLOW ? Set.of() : policy.piiTypes();
        ctx.redaction = new RedactionSession(types, policy.customTerms(), names);
        if (types.isEmpty()) {
            ctx.promptRedacted = lastUserText(ctx.request);
            return;
        }
        try {
            redactMessages(ctx);
        } catch (NameDetectionUnavailableException e) {
            // The policy asks for names to be masked and the model cannot answer: fail closed. The
            // partial counts of a refused request are not logged.
            ctx.redaction = null;
            meters.counter("prahari_pii_names_unavailable_total", "status", e.status().name()).increment();
            log.warn("Name detection unavailable for {} ({})", ctx.requestId, e.status());
            throw GatewayException.serviceUnavailable("pii_detector_unavailable",
                    "Name detection is not available right now and this key's policy requires it. Retry shortly.",
                    NAMES_RETRY_AFTER);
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

    /** Redacts every message's text and the tool-call arguments of earlier assistant turns. */
    private static void redactMessages(GatewayContext ctx) {
        for (JsonNode message : ctx.request.get("messages")) {
            ObjectNode m = (ObjectNode) message;
            redactText(ctx, m);
            // Earlier assistant turns carry tool-call arguments, which hold user data too.
            forEachToolArguments(m, (fn, args) -> fn.put("arguments", ctx.redaction.redactJson(args)));
        }
    }

    /** Message fields that hold prose. The caller sends an earlier answer back with its reasoning restored. */
    private static final Set<String> TEXT_FIELDS =
            Set.of("content", "text", "refusal", "reasoning", "reasoning_content", "summary", "thinking");

    /**
     * Redacts every text field of a message, at any depth and whatever a content part's type says:
     * a provider may read "input_text", a nested tool result or a part without a type.
     */
    private static void redactText(GatewayContext ctx, ObjectNode node) {
        for (String field : List.copyOf(node.propertyNames())) {
            JsonNode value = node.get(field);
            boolean text = TEXT_FIELDS.contains(field);
            if (text && value.isString()) {
                node.put(field, ctx.redaction.redact(value.stringValue()));
            } else if (value instanceof ObjectNode child) {
                redactText(ctx, child);
            } else if (value instanceof ArrayNode items) {
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i) instanceof ObjectNode child) {
                        redactText(ctx, child);
                    } else if (text && items.get(i).isString()) {
                        items.set(i, ctx.redaction.redact(items.get(i).stringValue()));
                    }
                }
            }
        }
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
        if (mayHoldRawPii(ctx, policy) && containsDetectablePii(ctx.request, storageTypes(policy))) {
            // ALLOW mode, or a policy that redacts only some types: caching would store raw PII.
            ctx.cacheBypassReason = "unredacted_pii";
            return;
        }
        try {
            ctx.cacheKeys = CacheKeys.of(ctx.modelAlias, ctx.request, mapper);
            ctx.lookup = cache.lookup(ctx.principal.tenantId(), policy, ctx.cacheKeys);
        } catch (RuntimeException e) {
            // The cache is an optimisation: if it or the embedder fails, serve the request upstream.
            log.warn("Cache lookup failed for {}: {}", ctx.requestId, e.getClass().getSimpleName());
            meters.counter("prahari_cache_errors_total", "stage", "lookup").increment();
            ctx.cacheKeys = null;
            ctx.lookup = null;
            ctx.cacheBypassReason = "cache_error";
        }
    }

    /** Stored prompt and response text is capped so one large request cannot fill the database. */
    static final int MAX_STORED_CHARS = 8_000;
    static final String TRUNCATION_MARKER = "\n[truncated]";

    /** Keeps the first {@link #MAX_STORED_CHARS} characters, never splitting a surrogate pair. */
    static String truncateForStorage(String text) {
        if (text == null || text.length() <= MAX_STORED_CHARS) {
            return text;
        }
        int end = MAX_STORED_CHARS;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + TRUNCATION_MARKER;
    }

    /**
     * Replaces every standard PII value with a non-restorable {@code [TYPE]} mask before storage.
     * {@code types} are the policy's {@link #storageTypes}. Names are not scrubbed here: the name model is opt-in and too slow to run on every stored text.
     */
    static String maskForStorage(String text, Set<PiiType> types) {
        if (text == null) {
            return null;
        }
        List<PiiDetector.Match> matches = PiiDetector.detect(text, types);
        if (matches.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (PiiDetector.Match m : matches) {
            out.append(text, cursor, m.start()).append('[').append(m.type().name()).append(']');
            cursor = m.end();
        }
        return out.append(text, cursor, text.length()).toString();
    }

    /**
     * True when the redacted request may still hold standard PII: ALLOW mode, or a policy that
     * skips some standard type. The opt-in types are not counted: secrets and names are masked only
     * by policies that turn {@link PiiType#SECRET} or {@link PiiType#PERSON} on.
     */
    private static boolean mayHoldRawPii(GatewayContext ctx, Policy policy) {
        return ctx.piiMode == Policy.PiiMode.ALLOW || !policy.piiTypes().containsAll(PiiType.STANDARD);
    }

    /** What is never stored raw, whatever the mode: every standard type, and secrets when the policy lists them. */
    private static Set<PiiType> storageTypes(Policy policy) {
        if (!policy.piiTypes().contains(PiiType.SECRET)) {
            return PiiType.STANDARD;
        }
        Set<PiiType> types = java.util.EnumSet.copyOf(PiiType.STANDARD);
        types.add(PiiType.SECRET);
        return types;
    }

    private static boolean containsDetectablePii(ObjectNode request, Set<PiiType> types) {
        RedactionSession probe = new RedactionSession(types);
        for (JsonNode message : request.get("messages")) {
            probe.redact(CacheKeysAccess.content(message));
            forEachToolArguments(message, (fn, args) -> probe.redact(args));
            if (probe.hasRedactions()) {
                return true;
            }
        }
        return false;
    }

    /** Visits {@code tool_calls[].function.arguments} and the legacy {@code function_call.arguments}. */
    private static void forEachToolArguments(JsonNode message, java.util.function.BiConsumer<ObjectNode, String> visitor) {
        JsonNode calls = message.get("tool_calls");
        if (calls != null && calls.isArray()) {
            for (JsonNode call : calls) {
                if (call.get("function") instanceof ObjectNode fn && fn.get("arguments") != null
                        && fn.get("arguments").isString()) {
                    visitor.accept(fn, fn.get("arguments").stringValue());
                }
            }
        }
        if (message.get("function_call") instanceof ObjectNode fn && fn.get("arguments") != null
                && fn.get("arguments").isString()) {
            visitor.accept(fn, fn.get("arguments").stringValue());
        }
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
        OutputGuard.Result guarded = ctx.time("output_guard", () -> guardReply(ctx, cached.content()));
        ctx.responseRedacted = guarded.text();
        String finishReason = guarded.replaced() ? CONTENT_FILTER : cached.finishReason();
        String restored = ctx.time("restore", () -> ctx.redaction.restore(guarded.text()));
        String id = "chatcmpl-" + ctx.requestId.substring(4);
        long created = clock.instant().getEpochSecond();

        if (ctx.stream) {
            sink.begin(headers(ctx));
            ctx.committed = true;
            ObjectNode first = chunk(id, created, cached.upstreamModel());
            ObjectNode delta = ((ObjectNode) first.get("choices").get(0)).putObject("delta");
            delta.put("role", "assistant");
            delta.put("content", restored);
            ((ObjectNode) first.get("choices").get(0)).putNull("finish_reason");
            sink.chunk(first);
            ObjectNode last = chunk(id, created, cached.upstreamModel());
            ((ObjectNode) last.get("choices").get(0)).putObject("delta");
            ((ObjectNode) last.get("choices").get(0)).put("finish_reason", finishReason);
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
        choice.put("finish_reason", finishReason);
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
        settle(ctx);

        JsonNode choices = body.get("choices");
        JsonNode firstChoice = choices != null && choices.isArray() && !choices.isEmpty() ? choices.get(0) : null;
        JsonNode message = firstChoice != null ? firstChoice.get("message") : null;
        String content = Json.text(message, "content");
        ctx.responseRedacted = content;
        maybeStore(ctx, content, Json.text(firstChoice, "finish_reason"), message != null && message.has("tool_calls"),
                choices != null ? choices.size() : 0);

        if (choices != null && ctx.principal.policy().outputRules().active()) {
            choices.forEach(c -> dropReasoning(c.get("message")));
        }
        if (content != null && message instanceof ObjectNode mo && firstChoice instanceof ObjectNode fc) {
            OutputGuard.Result guarded = ctx.time("output_guard", () -> guardReply(ctx, content));
            if (guarded.hits() > 0) {
                mo.put("content", guarded.text());
                ctx.responseRedacted = guarded.text();
                if (guarded.replaced()) {
                    fc.put("finish_reason", CONTENT_FILTER);
                }
            }
        }

        ctx.time("restore", () -> {
            if (choices != null) {
                for (JsonNode c : choices) {
                    if (!(c.get("message") instanceof ObjectNode mo)) {
                        continue;
                    }
                    if (mo.get("content") != null && mo.get("content").isString()) {
                        mo.put("content", ctx.redaction.restore(mo.get("content").stringValue()));
                    }
                    for (String field : REASONING_TEXT) {
                        if (Json.text(mo, field) != null) {
                            mo.put(field, ctx.redaction.restore(Json.text(mo, field)));
                        }
                    }
                    // Tools must receive real values, not placeholders.
                    forEachToolArguments(mo, (fn, args) -> fn.put("arguments", ctx.redaction.restoreJson(args)));
                }
            }
        });
        finish(ctx);
        return new GatewayResult(body, headers(ctx));
    }

    /** Where providers put a model's thinking next to its answer. */
    private static final List<String> REASONING_TEXT = List.of("reasoning", "reasoning_content");

    /**
     * Removes the model's thinking. Under output rules it could show a banned phrase that the guard
     * masks or replaces in the answer, and callers do not need it.
     */
    private static void dropReasoning(JsonNode message) {
        if (message instanceof ObjectNode m) {
            REASONING_TEXT.forEach(m::remove);
            m.remove("reasoning_details");
        }
    }

    private GatewayResult callStreaming(GatewayContext ctx, StreamSink sink) {
        RoutingService.StreamResult result = ctx.time("provider", () ->
                routing.stream(ctx.modelAlias, ctx.request, callOptions(ctx), breakers(ctx), ctx.attempts));
        ctx.provider = result.provider();
        ctx.upstreamModel = result.model();
        long streamStart = System.nanoTime();

        // One restorer per choice for content, and one per (choice, tool call) for tool arguments,
        // so a placeholder split across chunks is still restored.
        Map<Integer, StreamingRestorer> restorers = new HashMap<>();
        Map<Integer, Map<Integer, StreamingRestorer>> toolRestorers = new HashMap<>();
        Map<Integer, Map<String, StreamingRestorer>> reasoningRestorers = new HashMap<>();
        Map<Integer, StringBuilder> redactedText = new HashMap<>();
        // Tool arguments and reasoning: generated and billed, but not part of the answer's text.
        StringBuilder otherOutput = new StringBuilder();
        // The output guard sits in front of each restorer: it sees placeholders, never restored values.
        Map<Integer, StreamingOutputGuard> guards = new HashMap<>();
        OutputRules outputRules = ctx.principal.policy().outputRules();
        StringBuilder emittedRedacted = new StringBuilder();
        boolean filtered = false;
        String finishReason = null;
        boolean toolCalls = false;
        int choiceCount = 0;

        try (ProviderStream stream = result.stream()) {
            sink.begin(headers(ctx));
            ctx.committed = true;
            ObjectNode chunk = result.firstChunk();
            while (chunk != null) {
                JsonNode choices = chunk.get("choices");
                boolean usageOnly = choices == null || choices.isEmpty();
                if (choices != null) {
                    for (JsonNode node : choices) {
                        if (!(node instanceof ObjectNode c)) {
                            continue;
                        }
                        int index = Json.intValue(c, "index", 0);
                        choiceCount = Math.max(choiceCount, index + 1);
                        String fr = Json.text(c, "finish_reason");
                        // A finish chunk may have no delta; one is added so held-back text goes out before it.
                        ObjectNode d = c.get("delta") instanceof ObjectNode existing ? existing
                                : fr != null ? c.putObject("delta") : null;
                        if (d == null) {
                            continue;
                        }
                        StreamingRestorer restorer = restorers.computeIfAbsent(index, i -> ctx.redaction.streamingRestorer());
                        StreamingOutputGuard guard = guards.computeIfAbsent(index, i -> OutputGuard.streaming(outputRules));
                        collectOtherOutput(d, otherOutput);
                        if (outputRules.active()) {
                            dropReasoning(d);
                        } else {
                            restoreReasoning(ctx, d, reasoningRestorers.computeIfAbsent(index, i -> new TreeMap<>()), fr != null);
                        }
                        String text = Json.text(d, "content");
                        String safe = null;
                        if (text != null) {
                            redactedText.computeIfAbsent(index, i -> new StringBuilder()).append(text);
                            safe = guard != null ? guard.push(text) : text;
                        }
                        if (fr != null && guard != null) {
                            // The reply is complete: a phrase at its very end is found here, before the check below.
                            String held = guard.flush();
                            safe = safe != null ? safe + held : held.isEmpty() ? null : held;
                        }
                        if (safe != null) {
                            if (index == 0) {
                                emittedRedacted.append(safe);
                            }
                            d.put("content", restorer.push(safe));
                        }
                        if (guard != null && guard.tripped()) {
                            // A banned phrase under REPLACE: what came before it is out already. End
                            // the reply here with the policy's answer, as OpenAI does for filtered output.
                            String rest = restorer.flush();
                            String replacement = (emittedRedacted.isEmpty() ? "" : "\n\n") + outputRules.replacementText();
                            if (index == 0) {
                                emittedRedacted.append(replacement);
                            }
                            String current = Json.text(d, "content");
                            d.put("content", (current == null ? "" : current) + rest + replacement);
                            d.remove("tool_calls");
                            c.put("finish_reason", CONTENT_FILTER);
                            ctx.outputGuardAction = OutputRules.Action.REPLACE.name();
                            ctx.outputGuardHits += guard.hits();
                            filtered = true;
                            if (index == 0) {
                                finishReason = CONTENT_FILTER;
                            }
                            break;
                        }
                        if (d.has("tool_calls")) {
                            toolCalls = true;
                            restoreToolCallDeltas(ctx, d, toolRestorers.computeIfAbsent(index, i -> new TreeMap<>()));
                        }
                        if (fr != null) {
                            String rest = restorer.flush();
                            if (!rest.isEmpty()) {
                                String current = Json.text(d, "content");
                                d.put("content", (current == null ? "" : current) + rest);
                            }
                            flushToolRestorers(d, toolRestorers.remove(index));
                            if (index == 0) {
                                finishReason = fr;
                            }
                        }
                    }
                }
                // Forward usage chunks only if the caller asked for them; we always request them upstream.
                if (!usageOnly || ctx.includeUsage) {
                    sink.chunk(chunk);
                }
                if (filtered) {
                    break; // the upstream stream is closed by try-with-resources; usage is estimated
                }
                chunk = stream.next();
            }
            // Anything still held back (stream ended without a finish_reason) is emitted now.
            for (var entry : restorers.entrySet()) {
                ObjectNode tail = chunk("chatcmpl-" + ctx.requestId.substring(4), clock.instant().getEpochSecond(), ctx.upstreamModel);
                ObjectNode c = (ObjectNode) tail.get("choices").get(0);
                c.put("index", entry.getKey());
                ObjectNode d = c.putObject("delta");
                if (filtered) {
                    continue;
                }
                StreamingOutputGuard guard = guards.get(entry.getKey());
                String guardRest = guard != null ? guard.flush() : "";
                if (entry.getKey() == 0) {
                    emittedRedacted.append(guardRest);
                }
                String rest = entry.getValue().push(guardRest) + entry.getValue().flush();
                if (guard != null && guard.tripped()) {
                    String replacement = (emittedRedacted.isEmpty() ? "" : "\n\n") + outputRules.replacementText();
                    if (entry.getKey() == 0) {
                        emittedRedacted.append(replacement);
                        finishReason = CONTENT_FILTER;
                    }
                    d.put("content", rest + replacement);
                    c.put("finish_reason", CONTENT_FILTER);
                    ctx.outputGuardAction = OutputRules.Action.REPLACE.name();
                    ctx.outputGuardHits += guard.hits();
                    filtered = true;
                    sink.chunk(tail);
                    continue;
                }
                if (!rest.isEmpty()) {
                    d.put("content", rest);
                }
                restoreReasoning(ctx, d, reasoningRestorers.getOrDefault(entry.getKey(), Map.of()), true);
                flushToolRestorers(d, toolRestorers.remove(entry.getKey()));
                c.putNull("finish_reason");
                if (!d.isEmpty()) {
                    sink.chunk(tail);
                }
            }
            sink.done();
            result.outcome().succeeded();
            ctx.usage = !filtered && stream.usage() != null ? stream.usage() : estimatedStreamUsage(ctx, redactedText, otherOutput);
        } catch (ProviderException e) {
            // Mid-stream failure: the response is already committed, so report it in-band.
            result.outcome().failed(e);
            ctx.httpStatus = 502;
            ctx.errorCode = e.reason();
            log.info("Stream from {} failed mid-way for {}: {}", ctx.provider, ctx.requestId, e.reason());
            reportInBand(sink, "upstream_error", e.reason(),
                    "The model provider stopped the response early. Retry the request.");
            ctx.usage = estimatedStreamUsage(ctx, redactedText, otherOutput);
        } catch (ClientDisconnectedException e) {
            // The caller went away; the upstream stream is closed by try-with-resources. Charge what was generated.
            ctx.httpStatus = 499;
            ctx.errorCode = "client_disconnected";
            ctx.usage = estimatedStreamUsage(ctx, redactedText, otherOutput);
        } finally {
            // No-op if an outcome was already reported; otherwise the provider was not at fault.
            result.outcome().succeeded();
            ctx.stageMillis.merge("stream", (System.nanoTime() - streamStart) / 1_000_000.0, Double::sum);
        }

        ctx.costInr = pricing.costInr(ctx.provider, ctx.upstreamModel, ctx.usage);
        settle(ctx);
        String content = redactedText.containsKey(0) ? redactedText.get(0).toString() : null;
        if (!filtered) {
            guards.values().stream().filter(java.util.Objects::nonNull).forEach(g -> ctx.outputGuardHits += g.hits());
            if (ctx.outputGuardHits > 0) {
                ctx.outputGuardAction = OutputRules.Action.MASK.name();
            }
        }
        if (ctx.outputGuardHits > 0) {
            meters.counter("prahari_output_guard_total", "action", ctx.outputGuardAction).increment();
        }
        // The log keeps what the caller was shown (before restore); the cache keeps the provider's text.
        ctx.responseRedacted = ctx.outputGuardHits > 0 ? emittedRedacted.toString() : content;
        if (ctx.errorCode == null) {
            maybeStore(ctx, content, finishReason, toolCalls, choiceCount);
        }
        finish(ctx);
        return null;
    }

    static final String CONTENT_FILTER = "content_filter";

    /** Runs the policy's output guard on a complete reply and records what it did. */
    private OutputGuard.Result guardReply(GatewayContext ctx, String text) {
        OutputGuard.Result result = OutputGuard.apply(ctx.principal.policy().outputRules(), text);
        if (result.hits() > 0) {
            ctx.outputGuardHits = result.hits();
            ctx.outputGuardAction = (result.replaced() ? OutputRules.Action.REPLACE : OutputRules.Action.MASK).name();
            meters.counter("prahari_output_guard_total", "action", ctx.outputGuardAction).increment();
        }
        return result;
    }

    /** Adds a delta's tool arguments and reasoning, still redacted, to the text used to estimate tokens. */
    private static void collectOtherOutput(ObjectNode delta, StringBuilder out) {
        forEachToolArguments(delta, (fn, args) -> out.append(args));
        String reasoning = reasoningOf(delta);
        if (reasoning != null) {
            out.append(reasoning);
        }
    }

    /** The model's thinking. Some providers send the same text in both fields; it is counted once. */
    private static String reasoningOf(JsonNode message) {
        String reasoning = Json.text(message, "reasoning");
        return reasoning != null ? reasoning : Json.text(message, "reasoning_content");
    }

    private static void restoreReasoning(GatewayContext ctx, ObjectNode delta, Map<String, StreamingRestorer> byField, boolean end) {
        for (String field : REASONING_TEXT) {
            String text = Json.text(delta, field);
            StreamingRestorer r = text != null ? byField.computeIfAbsent(field, f -> ctx.redaction.streamingRestorer())
                    : byField.get(field);
            if (r == null) {
                continue;
            }
            String out = (text != null ? r.push(text) : "") + (end ? r.flush() : "");
            if (text != null || !out.isEmpty()) {
                delta.put(field, out);
            }
        }
    }

    private static void restoreToolCallDeltas(GatewayContext ctx, ObjectNode delta, Map<Integer, StreamingRestorer> byTool) {
        JsonNode calls = delta.get("tool_calls");
        if (calls == null || !calls.isArray()) {
            return;
        }
        for (JsonNode call : calls) {
            int toolIndex = Json.intValue(call, "index", 0);
            if (call.get("function") instanceof ObjectNode fn && fn.get("arguments") != null
                    && fn.get("arguments").isString()) {
                StreamingRestorer r = byTool.computeIfAbsent(toolIndex, i -> ctx.redaction.jsonStreamingRestorer());
                fn.put("arguments", r.push(fn.get("arguments").stringValue()));
            }
        }
    }

    /** Emits held-back tool arguments as extra {@code tool_calls} deltas, which clients append by index. */
    private static void flushToolRestorers(ObjectNode delta, Map<Integer, StreamingRestorer> byTool) {
        if (byTool == null) {
            return;
        }
        byTool.forEach((toolIndex, restorer) -> {
            String rest = restorer.flush();
            if (rest.isEmpty()) {
                return;
            }
            ArrayNode calls = delta.get("tool_calls") instanceof ArrayNode existing ? existing : delta.putArray("tool_calls");
            ObjectNode call = calls.addObject();
            call.put("index", toolIndex);
            call.putObject("function").put("arguments", rest);
        });
    }

    private static Usage estimatedStreamUsage(GatewayContext ctx, Map<Integer, StringBuilder> redactedText, StringBuilder other) {
        int completion = other.isEmpty() ? 0 : Usage.estimateTokens(other.toString());
        for (StringBuilder text : redactedText.values()) {
            completion += Usage.estimateTokens(text.toString());
        }
        return new Usage(estimatePromptTokens(ctx.request), completion, true);
    }

    /**
     * Charges the actual cost. If that fails after the answer was produced, the answer still goes
     * out: the hold is left in place for the sweeper rather than released at zero.
     */
    private void settle(GatewayContext ctx) {
        try {
            ctx.time("budget", () -> budgets.settle(ctx.reservation, ctx.costInr));
        } catch (RuntimeException e) {
            log.warn("Budget settle failed for {}; leaving the hold for the sweeper: {}", ctx.requestId,
                    e.getClass().getSimpleName());
        }
        ctx.reservation = BudgetService.Reservation.NONE;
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
        String storedPrompt = null;
        String storedResponse = null;
        if (storeContent) {
            boolean scrub = mayHoldRawPii(ctx, ctx.principal.policy());
            // ALLOW mode or a partial policy sends some PII upstream on purpose; it is still never persisted.
            storedPrompt = scrub ? maskForStorage(ctx.promptRedacted, storageTypes(ctx.principal.policy())) : ctx.promptRedacted;
            storedResponse = scrub ? maskForStorage(ctx.responseRedacted, storageTypes(ctx.principal.policy())) : ctx.responseRedacted;
            // Truncate after masking: cutting first could split a PII value so the detector misses it.
            storedPrompt = truncateForStorage(storedPrompt);
            storedResponse = truncateForStorage(storedResponse);
        }
        RequestLogEntry entry = new RequestLogEntry(
                Ids.newId(), ctx.principal.tenantId(), ctx.principal.keyId(), ctx.principal.keyPrefix(), ctx.requestId,
                alias, ctx.provider, ctx.upstreamModel, status, ctx.httpStatus, ctx.errorCode, cacheOutcome,
                ctx.lookup != null ? ctx.lookup.similarity() : null,
                ctx.usage.promptTokens(), ctx.usage.completionTokens(), ctx.costInr, ctx.savedInr, redactions,
                List.copyOf(ctx.attempts), roundTimings(ctx.stageMillis), latency, ctx.stream,
                storedPrompt, storedResponse, ctx.outputGuardAction, ctx.outputGuardHits,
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
        if (ctx.outputGuardHits > 0) {
            // Known before the body only for complete replies and cache hits; a stream logs it instead.
            h.put("x-prahari-output-guard", ctx.outputGuardAction.toLowerCase(java.util.Locale.ROOT) + "=" + ctx.outputGuardHits);
        }
        if (!ctx.stream) {
            h.put("x-prahari-cost-inr", ctx.costInr.stripTrailingZeros().toPlainString());
        }
        long fallbacks = ctx.attempts.stream().filter(a -> !"success".equals(a.outcome())).count();
        if (fallbacks > 0) {
            h.put("x-prahari-fallbacks", String.valueOf(fallbacks));
        }
        if (ctx.showRedacted && ctx.promptRedacted != null) {
            // The caller already holds the raw text, so echoing the masked copy reveals nothing new.
            // It lets a client show exactly what left for the provider.
            String shown = capCodePoints(ctx.promptRedacted, MAX_SHOWN_PROMPT_CHARS);
            h.put("x-prahari-redacted-prompt", java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(shown.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            if (shown.length() < ctx.promptRedacted.length()) {
                h.put("x-prahari-redacted-prompt-truncated", "true");
            }
        }
        return h;
    }

    /** Longest masked prompt echoed in {@code x-prahari-redacted-prompt}, keeping the header small. */
    static final int MAX_SHOWN_PROMPT_CHARS = 2000;

    /** The first {@code max} code points of {@code s}, never splitting a surrogate pair. */
    static String capCodePoints(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, max));
    }

    // ---------------------------------------------------------------- helpers

    private CallOptions callOptions(GatewayContext ctx) {
        return new CallOptions(providerTimeout, ctx.overrides.faultPlan(), streamIdleTimeout, maxStreamDuration);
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
        StringBuilder text = new StringBuilder();
        if (choices != null && !choices.isEmpty() && choices.get(0).get("message") instanceof ObjectNode message) {
            String content = Json.text(message, "content");
            text.append(content == null ? "" : content);
            collectOtherOutput(message, text);
        }
        return new Usage(estimatePromptTokens(ctx.request), text.isEmpty() ? 0 : Usage.estimateTokens(text.toString()), true);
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
