package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.Ids;
import ai.prahari.common.PrahariProperties;
import ai.prahari.gateway.ClientDisconnectedException;
import ai.prahari.gateway.ClientOptions;
import ai.prahari.gateway.GatewayContext;
import ai.prahari.gateway.GatewayService;
import ai.prahari.gateway.StreamSink;
import ai.prahari.pii.PiiType;
import ai.prahari.provider.CallOptions;
import ai.prahari.provider.LlmProvider;
import ai.prahari.provider.ProviderRegistry;
import ai.prahari.provider.ProviderResponse;
import ai.prahari.provider.ProviderStream;
import ai.prahari.provider.Usage;
import ai.prahari.tenancy.Policy;

/** Request-size limits, tool-call PII handling, disconnects and cache failure tolerance. */
class GatewayHardeningIntegrationTest extends IntegrationTestBase {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\[(?:AADHAAR|SECRET)_\\d+]");

    @Autowired
    ProviderRegistry registry;
    @Autowired
    GatewayService gateway;

    /** A scripted provider: records the last request and answers with tool calls or a slow stream. */
    static final class ScriptedProvider implements LlmProvider {
        final AtomicReference<ObjectNode> lastRequest = new AtomicReference<>();
        final tools.jackson.databind.ObjectMapper mapper;
        int slowChunks;

        ScriptedProvider(tools.jackson.databind.ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public String name() {
            return "scripted";
        }

        private String placeholder(ObjectNode body) {
            Matcher m = PLACEHOLDER.matcher(body.toString());
            return m.find() ? m.group() : "[AADHAAR_1]";
        }

        @Override
        public ProviderResponse chat(ObjectNode body, CallOptions options) {
            lastRequest.set(body);
            ObjectNode r = mapper.createObjectNode();
            r.put("id", "x");
            ObjectNode choice = r.putArray("choices").addObject();
            choice.put("index", 0);
            ObjectNode message = choice.putObject("message");
            message.put("role", "assistant");
            message.putNull("content");
            ObjectNode call = message.putArray("tool_calls").addObject();
            call.put("id", "call_1");
            call.put("type", "function");
            call.putObject("function").put("name", "kyc").put("arguments", "{\"aadhaar\":\"" + placeholder(body) + "\"}");
            choice.put("finish_reason", "tool_calls");
            return new ProviderResponse(r, new Usage(10, 5, false));
        }

        @Override
        public ProviderStream stream(ObjectNode body, CallOptions options) {
            lastRequest.set(body);
            List<ObjectNode> chunks = new ArrayList<>();
            if (slowChunks > 0) {
                for (int i = 0; i < slowChunks; i++) {
                    chunks.add(chunk("{\"index\":0,\"delta\":{\"content\":\"word \"}}"));
                }
            } else {
                String p = placeholder(body);
                String head = p.substring(0, 5);
                String tail = p.substring(5);
                // The placeholder is split across chunks, in both content and tool arguments.
                chunks.add(chunk("{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"Checking " + head + "\","
                        + "\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\","
                        + "\"function\":{\"name\":\"kyc\",\"arguments\":\"{\\\"aadhaar\\\":\\\"" + head + "\"}}]}}"));
                chunks.add(chunk("{\"index\":0,\"delta\":{\"content\":\"" + tail + "\","
                        + "\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"" + tail + "\\\"}\"}}]}}"));
                // The finish chunk has no delta at all: held-back text must still go out before it.
                chunks.add(chunk("{\"index\":0,\"finish_reason\":\"tool_calls\"}"));
            }
            int slow = slowChunks;
            return new ProviderStream() {
                int i;

                @Override
                public ObjectNode next() {
                    if (slow > 0) {
                        try {
                            Thread.sleep(10);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return i < chunks.size() ? chunks.get(i++) : null;
                }

                @Override
                public Usage usage() {
                    return null;
                }

                @Override
                public void close() {
                }
            };
        }

        private ObjectNode chunk(String choiceJson) {
            ObjectNode c = mapper.createObjectNode();
            c.put("id", "x");
            c.put("object", "chat.completion.chunk");
            c.put("model", "scripted-model");
            c.putArray("choices").add(mapper.readTree(choiceJson));
            return c;
        }
    }

    ScriptedProvider scripted;

    @BeforeEach
    void registerScriptedProvider() {
        scripted = new ScriptedProvider(mapper);
        registry.register(scripted);
        registry.defineRoute("test/scripted", List.of(new PrahariProperties.RouteTarget("scripted", "scripted-model")));
    }

    private String scriptedRequest(boolean stream, String userContent) {
        ObjectNode node = mapper.createObjectNode();
        node.put("model", "test/scripted");
        node.put("stream", stream);
        node.putArray("messages").addObject().put("role", "user").put("content", userContent);
        node.putArray("tools").addObject().put("type", "function").putObject("function").put("name", "kyc");
        return mapper.writeValueAsString(node);
    }

    // ---------------------------------------------------------------- request size

    @Test
    void oversizedBodyIs413WithoutBeingBufferedAndUnauthenticatedIs401() throws Exception {
        String key = key().plaintext();
        String big = userMessage("x".repeat(1_100_000), false);

        assertThat(chat(null, big).statusCode()).isEqualTo(401);
        var declared = chat(key, big);
        assertThat(declared.statusCode()).isEqualTo(413);
        assertThat(json(declared).at("/error/code").stringValue()).isEqualTo("request_too_large");

        // Chunked upload: no Content-Length to check up front, so the bounded read must catch it.
        var chunked = http.send(HttpRequest.newBuilder(URI.create(url("/v1/chat/completions")))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofString(big)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(chunked.statusCode()).isEqualTo(413);
    }

    @Test
    void moreThanOneChoiceIsRejectedWithTheParamNamed() throws Exception {
        String key = key().plaintext();
        var r = chat(key, "{\"model\":\"prahari/fast\",\"n\":3,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(json(r).at("/error/param").stringValue()).isEqualTo("n");
        assertThat(chat(key, "{\"model\":\"prahari/fast\",\"n\":1,\"messages\":[{\"role\":\"user\",\"content\":\"hi "
                + uniqueText() + "\"}]}").statusCode()).isEqualTo(200);
    }

    // ---------------------------------------------------------------- tool calls

    @Test
    void toolCallArgumentsAreRestoredForTheCaller() throws Exception {
        String key = key().plaintext();
        var r = chat(key, scriptedRequest(false, "Verify Aadhaar " + AADHAAR + " please " + uniqueText()));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(scripted.lastRequest.get().toString()).doesNotContain("2345");
        String args = json(r).at("/choices/0/message/tool_calls/0/function/arguments").stringValue();
        assertThat(args).isEqualTo("{\"aadhaar\":\"" + AADHAAR + "\"}");
    }

    private Policy secretsPolicy(Policy.PiiMode mode) {
        Set<PiiType> types = EnumSet.copyOf(PiiType.STANDARD);
        types.add(PiiType.SECRET);
        return policies.insert(new Policy(null, tenantId(), "secrets-" + UUID.randomUUID(), mode, types, true, true, 0.9,
                3600, Set.of(), 1000, 1_000_000, true, List.of()));
    }

    @Test
    void aSecretWithAQuoteKeepsToolCallArgumentsValidJson() throws Exception {
        String password = "Rain\"20\\20x";
        String key = key(secretsPolicy(Policy.PiiMode.REDACT), null).plaintext();
        ObjectNode node = mapper.createObjectNode();
        node.put("model", "test/scripted");
        node.putArray("messages").addObject().put("role", "user").put("content", "password='" + password + "' " + uniqueText());

        var r = chat(key, mapper.writeValueAsString(node));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(scripted.lastRequest.get().at("/messages/0/content").stringValue()).startsWith("password='[SECRET_1]' ");
        String args = json(r).at("/choices/0/message/tool_calls/0/function/arguments").stringValue();
        assertThat(mapper.readTree(args).get("aadhaar").stringValue()).isEqualTo(password);
    }

    @Test
    void allowModeNeverStoresSecretsThePolicyLists() throws Exception {
        String password = "Rain@2020-" + UUID.randomUUID().toString().substring(0, 8);
        String key = key(secretsPolicy(Policy.PiiMode.ALLOW), null).plaintext();
        String body = userMessage("Login fails with DB_PASSWORD=" + password + " " + uniqueText(), false);
        var first = chat(key, body);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(chat(key, body).headers().firstValue("x-prahari-cache")).hasValue("bypass");
        logWriter.drainAll();
        String logged = jdbc.sql("SELECT prompt_redacted FROM request_logs WHERE request_id = ?")
                .param(first.headers().firstValue("x-prahari-request-id").orElseThrow()).query(String.class).single();
        assertThat(logged).contains("DB_PASSWORD=[SECRET]").doesNotContain(password);
    }

    @Test
    void toolCallArgumentsInHistoryAreRedactedBeforeTheProvider() throws Exception {
        String key = key().plaintext();
        ObjectNode node = mapper.createObjectNode();
        node.put("model", "test/scripted");
        var messages = node.putArray("messages");
        messages.addObject().put("role", "user").put("content", "Check my KYC " + uniqueText());
        ObjectNode assistant = messages.addObject().put("role", "assistant");
        assistant.putNull("content");
        assistant.putArray("tool_calls").addObject().put("id", "call_0").put("type", "function")
                .putObject("function").put("name", "kyc").put("arguments", "{\"aadhaar\":\"" + AADHAAR + "\"}");
        messages.addObject().put("role", "tool").put("tool_call_id", "call_0").put("content", "verified");

        var r = chat(key, mapper.writeValueAsString(node));

        assertThat(r.statusCode()).isEqualTo(200);
        String sent = scripted.lastRequest.get().toString();
        assertThat(sent).doesNotContain("2345").contains("[AADHAAR_1]");
    }

    @Test
    void streamedToolArgumentsAndContentAreRestoredBeforeTheFinishChunk() throws Exception {
        String key = key().plaintext();
        var r = chat(key, scriptedRequest(true, "Verify Aadhaar " + AADHAAR + " now " + uniqueText()));
        assertThat(r.statusCode()).isEqualTo(200);

        StringBuilder content = new StringBuilder();
        StringBuilder args = new StringBuilder();
        boolean finished = false;
        boolean textAfterFinish = false;
        for (String line : r.body().split("\n")) {
            if (!line.startsWith("data: {")) {
                continue;
            }
            JsonNode chunk = mapper.readTree(line.substring(6));
            for (JsonNode c : chunk.path("choices")) {
                JsonNode delta = c.path("delta");
                boolean hasText = delta.hasNonNull("content") || delta.has("tool_calls");
                if (finished && hasText) {
                    textAfterFinish = true;
                }
                if (delta.hasNonNull("content")) {
                    content.append(delta.get("content").stringValue());
                }
                for (JsonNode call : delta.path("tool_calls")) {
                    args.append(call.path("function").path("arguments").asString(""));
                }
                if (c.hasNonNull("finish_reason")) {
                    finished = true;
                }
            }
        }
        assertThat(content.toString()).isEqualTo("Checking " + AADHAAR);
        assertThat(args.toString()).isEqualTo("{\"aadhaar\":\"" + AADHAAR + "\"}");
        assertThat(finished).isTrue();
        assertThat(textAfterFinish).isFalse();
        assertThat(r.body()).doesNotContain("[AADHAAR").endsWith("data: [DONE]\n\n");
    }

    // ---------------------------------------------------------------- disconnects

    @Test
    void clientDisconnectDuringALiveStreamIsLogged499AndSettled() throws Exception {
        scripted.slowChunks = 400;
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("100"));
        var response = http.send(HttpRequest.newBuilder(URI.create(url("/v1/chat/completions")))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + issued.plaintext())
                .POST(HttpRequest.BodyPublishers.ofString(scriptedRequest(true, "long story " + uniqueText())))
                .build(), HttpResponse.BodyHandlers.ofInputStream());
        String requestId = response.headers().firstValue("x-prahari-request-id").orElseThrow();
        try (InputStream in = response.body()) {
            assertThat(in.readNBytes(200)).isNotEmpty();
        }

        Map<String, Object> row = awaitLogRow(requestId);
        assertThat(row.get("http_status")).isEqualTo(499);
        assertThat(row.get("error_code")).isEqualTo("client_disconnected");
        assertThat(budgets.usage(tenantId(), issued.id())).allSatisfy(u ->
                assertThat(u.reservedInr()).isEqualByComparingTo(BigDecimal.ZERO));
    }

    @Test
    void clientDisconnectDuringACachedStreamIsNotAServerError() throws Exception {
        var issued = key();
        String body = userMessage("Cached then dropped " + uniqueText(), true);
        assertThat(chat(issued.plaintext(), body).statusCode()).isEqualTo(200); // fills the cache

        StreamSink dropping = new StreamSink() {
            @Override
            public void begin(Map<String, String> headers) {
            }

            @Override
            public void chunk(ObjectNode chunk) {
                throw new ClientDisconnectedException(new IOException("Broken pipe"));
            }

            @Override
            public void error(String type, String code, String message) {
                throw new AssertionError("no in-band error expected after a disconnect");
            }

            @Override
            public void done() {
            }
        };
        var ctx = new GatewayContext(Ids.newRequestId(), GatewayContext.Overrides.NONE);
        var result = gateway.handle(ctx, issued.plaintext(), null, (ObjectNode) mapper.readTree(body),
                new ClientOptions(false, null), dropping);

        assertThat(result).isNull();
        assertThat(ctx.cacheOutcome()).isEqualTo("exact");
        Map<String, Object> row = awaitLogRow(ctx.requestId());
        assertThat(row.get("http_status")).isEqualTo(499);
        assertThat(row.get("error_code")).isEqualTo("client_disconnected");
    }

    // ---------------------------------------------------------------- cache safety

    @Test
    void cacheFailureFallsThroughToTheProvider() throws Exception {
        String key = key().plaintext();
        jdbc.sql("ALTER TABLE cache_entries RENAME TO cache_entries_offline").update();
        try {
            var r = chat(key, userMessage("Cache is down " + uniqueText(), false));
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.headers().firstValue("x-prahari-cache")).hasValue("bypass");
            assertThat(r.headers().firstValue("x-prahari-provider")).hasValue("simulated-primary");
        } finally {
            jdbc.sql("ALTER TABLE cache_entries_offline RENAME TO cache_entries").update();
        }
    }

    @Test
    void databaseErrorDuringKeyLookupStillReturnsTheOpenAiEnvelope() throws Exception {
        // A fresh key is not in the principal cache yet, so authentication must hit the database.
        String key = key().plaintext();
        jdbc.sql("ALTER TABLE api_keys RENAME TO api_keys_offline").update();
        try {
            var r = chat(key, userMessage("db down " + uniqueText(), false));
            assertThat(r.statusCode()).isEqualTo(500);
            assertThat(r.headers().firstValue("x-prahari-request-id")).isPresent();
            JsonNode error = json(r).get("error");
            assertThat(error.get("code").stringValue()).isEqualTo("internal_error");
            assertThat(error.get("type").stringValue()).isEqualTo("server_error");
            assertThat(r.body()).doesNotContain("api_keys").doesNotContain("SQL");
        } finally {
            jdbc.sql("ALTER TABLE api_keys_offline RENAME TO api_keys").update();
        }
    }

    @Test
    void allowModeNeverWritesRawPiiToTheCache() throws Exception {
        String key = key(policy(Policy.PiiMode.ALLOW, 1000), null).plaintext();
        String body = userMessage("Aadhaar " + AADHAAR + " status " + uniqueText(), false);
        var first = chat(key, body);
        var second = chat(key, body);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.headers().firstValue("x-prahari-cache")).hasValue("bypass");
        long raw = jdbc.sql("SELECT count(*) FROM cache_entries WHERE prompt_redacted LIKE ? OR response_redacted::text LIKE ?")
                .params("%" + AADHAAR + "%", "%" + AADHAAR + "%").query(Long.class).single();
        assertThat(raw).isZero();

        // ALLOW sends the value upstream on purpose, but request logs still never persist it.
        logWriter.drainAll();
        String requestId = first.headers().firstValue("x-prahari-request-id").orElseThrow();
        String logged = jdbc.sql("SELECT prompt_redacted FROM request_logs WHERE request_id = ?")
                .param(requestId).query(String.class).single();
        assertThat(logged).contains("[AADHAAR]").doesNotContain(AADHAAR);
        long rawInLogs = jdbc.sql("SELECT count(*) FROM request_logs WHERE prompt_redacted LIKE ? OR response_redacted LIKE ?")
                .params("%" + AADHAAR + "%", "%" + AADHAAR + "%").query(Long.class).single();
        assertThat(rawInLogs).isZero();
    }

    @Test
    void partialPiiPolicyCachesOnlyRequestsWithoutUnredactedPii() throws Exception {
        Policy panOnly = policies.insert(new Policy(null, tenantId(), "pan-only-" + UUID.randomUUID(), Policy.PiiMode.REDACT,
                EnumSet.of(PiiType.PAN), true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true, List.of()));
        String key = key(panOnly, null).plaintext();

        String withAadhaar = userMessage("Aadhaar " + AADHAAR + " check " + uniqueText(), false);
        chat(key, withAadhaar);
        assertThat(chat(key, withAadhaar).headers().firstValue("x-prahari-cache")).hasValue("bypass");

        String clean = userMessage("Branch timings " + uniqueText(), false);
        chat(key, clean);
        assertThat(chat(key, clean).headers().firstValue("x-prahari-cache")).hasValue("exact");
    }

    private Map<String, Object> awaitLogRow(String requestId) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            logWriter.drainAll();
            var rows = jdbc.sql("SELECT http_status, error_code FROM request_logs WHERE request_id = ?")
                    .param(requestId).query().listOfRows();
            if (!rows.isEmpty()) {
                return rows.getFirst();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("no request log for " + requestId);
    }

    @Test
    void oversizedDashboardAndPublicBodiesAre413() throws Exception {
        String big = "{\"question\":\"" + "a".repeat(1_100_000) + "\"}";
        for (String path : List.of("/api/v1/ask/search", "/%61pi/v1/ask/search", "/api/v1/ask", "/api/v1/demo/playground", "/api/v1/auth/login")) {
            for (var body : List.of(HttpRequest.BodyPublishers.ofString(big),
                    HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofString(big)))) {
                var r = http.send(HttpRequest.newBuilder(URI.create(url(path))).header("Content-Type", "application/json")
                        .POST(body).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(r.statusCode()).as(path).isEqualTo(413);
                assertThat(json(r).get("detail").stringValue()).contains("1048576");
            }
        }
    }

    @Test
    void invalidTokenLimitsAre400() throws Exception {
        String key = key().plaintext();
        for (String field : List.of("max_tokens", "max_completion_tokens")) {
            for (String value : List.of("3000000000", "512.5", "0", "-1", "\"many\"")) {
                var r = chat(key, "{\"model\":\"prahari/fast\",\"" + field + "\":" + value
                        + ",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
                assertThat(r.statusCode()).as(field + "=" + value).isEqualTo(400);
                assertThat(json(r).at("/error/param").stringValue()).isEqualTo(field);
            }
        }
    }

    @Test
    void aHugeTokenLimitDoesNotRefillTheTokenBucket() throws Exception {
        var issued = key();
        chat(issued.plaintext(), "{\"model\":\"prahari/fast\",\"max_tokens\":2147483647,"
                + "\"messages\":[{\"role\":\"user\",\"content\":\"hi " + uniqueText() + "\"}]}");
        double left = jdbc.sql("SELECT tokens FROM rate_limit_buckets WHERE bucket_key = ?").param("tpm:" + issued.id())
                .query(Double.class).single();
        assertThat(left).isLessThan(1_000);
    }

    @Test
    void swaggerUiOpensWithoutASession() throws Exception {
        var redirect = http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/docs"))).build(),
                HttpResponse.BodyHandlers.ofString());
        String target = redirect.headers().firstValue("location").orElse("/api/v1/docs");
        var page = http.send(HttpRequest.newBuilder(URI.create(url("/")).resolve(target)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("Swagger UI");
    }
}
