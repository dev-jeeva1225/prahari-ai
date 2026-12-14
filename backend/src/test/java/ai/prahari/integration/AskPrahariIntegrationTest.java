package ai.prahari.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import tools.jackson.databind.JsonNode;

import ai.prahari.tenancy.TenantBootstrap;

/** Ask Prahari end to end: search, and written answers that go through the gateway itself. */
class AskPrahariIntegrationTest extends IntegrationTestBase {

    @Test
    void statusReportsTheIndexAndThatAnswersAreOn() throws Exception {
        JsonNode status = json(get("/api/v1/ask/status"));
        assertThat(status.get("chunks").intValue()).isGreaterThan(300);
        assertThat(status.get("answers").booleanValue()).isTrue();
    }

    @Test
    void searchFindsTheSectionThatNamesAnExactIdentifier() throws Exception {
        HttpResponse<String> r = get("/api/v1/ask/search?q=" + URLEncoder.encode("insufficient_quota", StandardCharsets.UTF_8));
        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode sources = json(r).get("sources");
        assertThat(sources).isNotEmpty();
        assertThat(sources.get(0).get("excerpt").stringValue()).contains("insufficient_quota");
        assertThat(sources.get(0).get("number").intValue()).isEqualTo(1);
        // One result per section.
        List<String> sections = sources.valueStream()
                .map(s -> s.get("path").stringValue() + "#" + s.get("anchor").stringValue()).toList();
        assertThat(sections).doesNotHaveDuplicates();
    }

    @Test
    void searchRejectsAnEmptyOrOverlongQuestion() throws Exception {
        assertThat(get("/api/v1/ask/search?q=").statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/ask/search?q=" + "a".repeat(301)).statusCode()).isEqualTo(400);
        assertThat(postAsk("{\"question\":\"  \"}").statusCode()).isEqualTo(400);
    }

    @Test
    void answerCitesSourcesAndRunsThroughTheGatewayWithTheDocsBotKey() throws Exception {
        stubAnswer("The cache adds the x-prahari-cache header [1]. It can also say guard_blocked [2, 9].");
        String question = "What does the x-prahari-cache header mean? " + uniqueText();

        JsonNode answer = json(postAsk(mapper.writeValueAsString(mapper.createObjectNode().put("question", question))));

        assertThat(answer.get("reason").isNull()).isTrue();
        // [9] names no source, so it is dropped; [1] and [2] stay.
        assertThat(answer.get("answer").stringValue())
                .isEqualTo("The cache adds the x-prahari-cache header [1]. It can also say guard_blocked [2].");
        assertThat(answer.get("cited").valueStream().map(JsonNode::intValue).toList()).containsExactly(1, 2);
        assertThat(answer.get("trace").get("provider").stringValue()).isEqualTo("capture");

        String sent = onlyUpstreamBody();
        assertThat(sent).contains("NOT_IN_DOCS", "Sources:", "[1] ", "x-prahari-cache");
        String requestId = answer.get("trace").get("requestId").stringValue();
        logWriter.drainAll();
        String keyName = jdbc.sql("""
                SELECT k.name FROM request_logs l JOIN api_keys k ON k.id = l.api_key_id WHERE l.request_id = ?
                """).param(requestId).query(String.class).single();
        assertThat(keyName).isEqualTo(TenantBootstrap.DOCS_KEY_NAME);
    }

    @Test
    void notInDocsAndUncitedRepliesFallBackToSources() throws Exception {
        stubAnswer("NOT_IN_DOCS");
        JsonNode notInDocs = json(postAsk(question("How do I configure the semantic cache threshold? " + uniqueText())));
        assertThat(notInDocs.get("reason").stringValue()).isEqualTo("NOT_IN_DOCS");
        assertThat(notInDocs.get("answer").isNull()).isTrue();
        assertThat(notInDocs.get("sources")).isNotEmpty();

        stubAnswer("The threshold is 0.90 by default.");
        JsonNode uncited = json(postAsk(question("How do I configure the semantic cache threshold? " + uniqueText())));
        assertThat(uncited.get("reason").stringValue()).isEqualTo("UNCITED");
        assertThat(uncited.get("sources")).isNotEmpty();
    }

    @Test
    void providerFailureStillReturnsSources() throws Exception {
        UPSTREAM.resetAll();
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json").withBody("{\"error\":{\"message\":\"bad\"}}")));
        JsonNode answer = json(postAsk(question("How does the circuit breaker work? " + uniqueText())));
        assertThat(answer.get("reason").stringValue()).isEqualTo("UNAVAILABLE");
        assertThat(answer.get("sources")).isNotEmpty();
    }

    private String question(String text) {
        return mapper.writeValueAsString(mapper.createObjectNode().put("question", text));
    }

    private static void stubAnswer(String content) {
        UPSTREAM.resetAll();
        String escaped = content.replace("\"", "\\\"");
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"capture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"%s"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":900,"completion_tokens":30,"total_tokens":930}}
                        """.formatted(escaped))));
    }

    private static String onlyUpstreamBody() {
        List<LoggedRequest> requests = UPSTREAM.findAll(postRequestedFor(urlEqualTo("/v1/chat/completions")));
        assertThat(requests).hasSize(1);
        return requests.getFirst().getBodyAsString();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url(path))).timeout(Duration.ofSeconds(30)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postAsk(String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/ask"))).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
