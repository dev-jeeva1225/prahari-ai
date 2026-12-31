package ai.prahari.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import ai.prahari.guard.OutputRules;
import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.Policy;

/** The output guard on real requests: complete replies, streams, cache hits and the request log. */
class OutputGuardIntegrationTest extends IntegrationTestBase {

    /** The provider's answer. The user's phone is a placeholder here, as Prahari masked it. */
    private static final String ANSWER = "Our fund is risk-free with guaranteed returns. We will call [PHONE_1].";
    private static final String PHONE = "9876543210";

    @BeforeEach
    void stubUpstream() {
        UPSTREAM.resetAll();
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.stream", com.github.tomakehurst.wiremock.client.WireMock.equalTo("true")))
                .atPriority(1)
                .willReturn(aResponse().withHeader("Content-Type", "text/event-stream").withBody(sse())));
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .atPriority(2)
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"capture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"%s"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":10,"completion_tokens":12,"total_tokens":22}}
                        """.formatted(ANSWER))));
    }

    /** The same answer streamed, with a banned phrase split across two chunks. */
    private static String sse() {
        String chunk = "{\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"capture-model\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":%s},\"finish_reason\":%s}]}";
        return "data: " + chunk.formatted("\"Our fund is risk-free with guaran\"", "null") + "\n\n"
                + "data: " + chunk.formatted("\"teed returns. We will call [PHO\"", "null") + "\n\n"
                + "data: " + chunk.formatted("\"NE_1].\"", "null") + "\n\n"
                + "data: " + chunk.formatted("\"\"", "\"stop\"") + "\n\n"
                + "data: [DONE]\n\n";
    }

    private Policy policy(OutputRules rules) {
        return policies.insert(new Policy(null, tenantId(), "guard-" + uniqueText(), Policy.PiiMode.REDACT,
                PiiType.STANDARD, true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true, List.of(), rules));
    }

    private String request(String prompt, boolean stream) {
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.put("stream", stream);
        node.putArray("messages").addObject().put("role", "user").put("content", prompt);
        return mapper.writeValueAsString(node);
    }

    private static String prompt() {
        return "Call me on " + PHONE + " about the fund " + uniqueText();
    }

    /** The concatenated content of an SSE response, and its last finish_reason. */
    private String[] streamed(HttpResponse<String> r) {
        StringBuilder content = new StringBuilder();
        String finish = null;
        for (String line : r.body().split("\n")) {
            if (!line.startsWith("data: ") || line.equals("data: [DONE]")) {
                continue;
            }
            JsonNode c = mapper.readTree(line.substring(6)).path("choices").path(0);
            if (c.path("delta").has("content")) {
                content.append(c.path("delta").path("content").asString());
            }
            if (c.hasNonNull("finish_reason")) {
                finish = c.path("finish_reason").asString();
            }
        }
        return new String[] {content.toString(), finish};
    }

    private static final OutputRules MASK =
            new OutputRules(List.of("risk-free", "guaranteed returns"), OutputRules.Action.MASK, null);
    private static final OutputRules REPLACE =
            new OutputRules(List.of("guaranteed returns"), OutputRules.Action.REPLACE, "Please speak to an advisor.");

    @Test
    void masksBannedPhrasesAndStillRestoresTheUsersData() throws Exception {
        var key = key(policy(MASK), null);
        HttpResponse<String> r = chat(key.plaintext(), request(prompt(), false));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json(r).at("/choices/0/message/content").asString())
                .isEqualTo("Our fund is [REMOVED] with [REMOVED]. We will call " + PHONE + ".");
        assertThat(json(r).at("/choices/0/finish_reason").asString()).isEqualTo("stop");
        assertThat(r.headers().firstValue("x-prahari-output-guard")).hasValue("mask=2");

        logWriter.drainAll();
        var row = jdbc.sql("SELECT output_guard_action, output_guard_hits, response_redacted FROM request_logs WHERE request_id = ?")
                .param(r.headers().firstValue("x-prahari-request-id").orElseThrow())
                .query((rs, i) -> List.of(rs.getString(1), String.valueOf(rs.getInt(2)), rs.getString(3))).single();
        assertThat(row.get(0)).isEqualTo("MASK");
        assertThat(row.get(1)).isEqualTo("2");
        // The log keeps what the user was shown, still with the phone masked.
        assertThat(row.get(2)).isEqualTo("Our fund is [REMOVED] with [REMOVED]. We will call [PHONE_1].");
    }

    @Test
    void masksAPhraseSplitAcrossStreamChunks() throws Exception {
        var key = key(policy(MASK), null);
        HttpResponse<String> r = chat(key.plaintext(), request(prompt(), true));
        String[] out = streamed(r);
        assertThat(out[0]).isEqualTo("Our fund is [REMOVED] with [REMOVED]. We will call " + PHONE + ".");
        assertThat(out[1]).isEqualTo("stop");
    }

    @Test
    void replaceSwapsTheReplyAndMarksItFiltered() throws Exception {
        var key = key(policy(REPLACE), null);
        HttpResponse<String> r = chat(key.plaintext(), request(prompt(), false));
        assertThat(json(r).at("/choices/0/message/content").asString()).isEqualTo("Please speak to an advisor.");
        assertThat(json(r).at("/choices/0/finish_reason").asString()).isEqualTo("content_filter");
        assertThat(r.headers().firstValue("x-prahari-output-guard")).hasValue("replace=1");
    }

    @Test
    void replaceEndsAStreamAtThePhrase() throws Exception {
        var key = key(policy(REPLACE), null);
        HttpResponse<String> r = chat(key.plaintext(), request(prompt(), true));
        String[] out = streamed(r);
        assertThat(out[0]).isEqualTo("Our fund is risk-free with \n\nPlease speak to an advisor.");
        assertThat(out[1]).isEqualTo("content_filter");
        assertThat(r.body()).doesNotContain("returns").contains("data: [DONE]");
    }

    @Test
    void theCacheKeepsTheProviderTextSoEachPolicyGuardsItsOwnHits() throws Exception {
        String prompt = prompt();
        var open = key(policy(OutputRules.NONE), null);
        var guarded = key(policy(MASK), null);

        HttpResponse<String> first = chat(open.plaintext(), request(prompt, false));
        assertThat(json(first).at("/choices/0/message/content").asString()).contains("risk-free");

        HttpResponse<String> hit = chat(guarded.plaintext(), request(prompt, false));
        assertThat(hit.headers().firstValue("x-prahari-cache")).hasValue("exact");
        assertThat(json(hit).at("/choices/0/message/content").asString()).doesNotContain("risk-free").contains("[REMOVED]");

        HttpResponse<String> again = chat(open.plaintext(), request(prompt, false));
        assertThat(again.headers().firstValue("x-prahari-cache")).hasValue("exact");
        assertThat(json(again).at("/choices/0/message/content").asString()).contains("risk-free");
        assertThat(UPSTREAM.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aPolicyWithoutPhrasesChangesNothing() throws Exception {
        var key = key(policy(OutputRules.NONE), null);
        HttpResponse<String> r = chat(key.plaintext(), request(prompt(), true));
        assertThat(streamed(r)[0]).isEqualTo(ANSWER.replace("[PHONE_1]", PHONE));
        assertThat(r.headers().map().keySet().stream().collect(Collectors.toSet())).doesNotContain("x-prahari-output-guard");
    }

    private void stubStream(String... deltas) {
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions")).atPriority(0)
                .willReturn(aResponse().withHeader("Content-Type", "text/event-stream").withBody(
                        java.util.Arrays.stream(deltas)
                                .map(d -> "data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"capture-model\","
                                        + "\"choices\":[{\"index\":0," + d + "}]}\n\n")
                                .collect(Collectors.joining()) + "data: [DONE]\n\n")));
    }

    private void assertReplacedAtTheEnd(HttpResponse<String> r) {
        String[] out = streamed(r);
        assertThat(out[0]).isEqualTo("Our fund has \n\nPlease speak to an advisor.");
        assertThat(out[1]).isEqualTo("content_filter");
        logWriter.drainAll();
        assertThat(jdbc.sql("SELECT output_guard_action FROM request_logs WHERE request_id = ?")
                .param(r.headers().firstValue("x-prahari-request-id").orElseThrow()).query(String.class).single())
                .isEqualTo("REPLACE");
    }

    @Test
    void replaceWorksWhenTheStreamEndsWithThePhrase() throws Exception {
        var key = key(policy(REPLACE), null);
        stubStream("\"delta\":{\"content\":\"Our fund has guaran\"}", "\"delta\":{\"content\":\"teed returns.\"}",
                "\"delta\":{},\"finish_reason\":\"stop\"");
        assertReplacedAtTheEnd(chat(key.plaintext(), request(prompt(), true)));
        // The last text and the finish reason in one chunk.
        stubStream("\"delta\":{\"content\":\"Our fund has guaran\"}",
                "\"delta\":{\"content\":\"teed returns.\"},\"finish_reason\":\"stop\"");
        assertReplacedAtTheEnd(chat(key.plaintext(), request(prompt(), true)));
        // No finish reason at all.
        stubStream("\"delta\":{\"content\":\"Our fund has guaran\"}", "\"delta\":{\"content\":\"teed returns.\"}");
        assertReplacedAtTheEnd(chat(key.plaintext(), request(prompt(), true)));
    }

    @Test
    void reasoningIsDroppedUnderOutputRulesAndRestoredWithoutThem() throws Exception {
        String[] deltas = {"\"delta\":{\"reasoning\":\"Mention guaranteed returns to [PHO\"}",
                "\"delta\":{\"reasoning\":\"NE_1]\"}", "\"delta\":{\"content\":\"Hello.\"}", "\"delta\":{},\"finish_reason\":\"stop\""};
        stubStream(deltas);
        HttpResponse<String> guarded = chat(key(policy(MASK), null).plaintext(), request(prompt(), true));
        assertThat(guarded.body()).doesNotContain("reasoning").doesNotContain("guaranteed");
        assertThat(streamed(guarded)[0]).isEqualTo("Hello.");

        HttpResponse<String> open = chat(key(policy(OutputRules.NONE), null).plaintext(), request(prompt(), true));
        assertThat(open.body()).contains("guaranteed returns").contains(PHONE).doesNotContain("NE_1]");

        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions")).atPriority(0)
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"capture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","reasoning":"guaranteed returns for [PHONE_1]",
                         "content":"Hello."},"finish_reason":"stop"}]}""")));
        HttpResponse<String> complete = chat(key(policy(MASK), null).plaintext(), request(prompt(), false));
        assertThat(json(complete).at("/choices/0/message").has("reasoning")).isFalse();
        HttpResponse<String> completeOpen = chat(key(policy(new OutputRules(List.of(), OutputRules.Action.MASK, null)), null)
                .plaintext(), request(prompt(), false));
        assertThat(json(completeOpen).at("/choices/0/message/reasoning").asString()).isEqualTo("guaranteed returns for " + PHONE);
        // The provider sent no usage, so tokens are estimated, reasoning included.
        assertThat(json(completeOpen).at("/choices/0/message/content").asString()).isEqualTo("Hello.");
    }
}
