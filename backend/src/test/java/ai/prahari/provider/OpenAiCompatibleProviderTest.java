package ai.prahari.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.WireMockServer;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class OpenAiCompatibleProviderTest {

    private static WireMockServer server;
    private static final ObjectMapper mapper = JsonMapper.builder().build();
    private OpenAiCompatibleProvider provider;

    @BeforeAll
    static void start() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        provider = new OpenAiCompatibleProvider("fake", server.baseUrl() + "/v1/", "secret-key",
                HttpClient.newHttpClient(), mapper);
    }

    private ObjectNode body() {
        return (ObjectNode) mapper.readTree("{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
    }

    private static CallOptions opts() {
        return new CallOptions(Duration.ofSeconds(5), FaultPlan.NONE);
    }

    @Test
    void nonStreamingSuccessReturnsBodyAndUsage() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"id\":\"x\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"hello\"},"
                        + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2}}")));

        ProviderResponse r = provider.chat(body(), opts());

        assertThat(r.usage()).isEqualTo(new Usage(3, 2, false));
        assertThat(r.body().get("choices").get(0).get("message").get("content").stringValue()).isEqualTo("hello");
        server.verify(postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer secret-key"))
                .withRequestBody(matchingJsonPath("$.stream", equalTo("false"))));
    }

    @Test
    void rateLimitIsRetryableWithRetryAfter() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(429)
                .withHeader("Retry-After", "7").withBody("{\"error\":{\"message\":\"slow down\"}}")));

        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.status()).isEqualTo(429);
                    assertThat(e.reason()).isEqualTo("rate_limited");
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(e.getMessage()).contains("slow down");
                });
    }

    @Test
    void serverErrorIsRetryable() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.retryable()).isTrue());
    }

    @Test
    void badRequestIsNotRetryable() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(400)
                .withBody("[{\"error\":{\"message\":\"bad model\"}}]")));

        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isFalse();
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.getMessage()).contains("bad model");
                });
    }

    @Test
    void timeoutIsRetryable() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200).withFixedDelay(1500)));
        assertThatThrownBy(() -> provider.chat(body(), new CallOptions(Duration.ofMillis(300), FaultPlan.NONE)))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.reason()).isEqualTo("timeout");
                });
    }

    @Test
    void connectionRefusedIsRetryable() {
        var dead = new OpenAiCompatibleProvider("dead", "http://127.0.0.1:1/v1", "k", HttpClient.newHttpClient(), mapper);
        assertThatThrownBy(() -> dead.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.retryable()).isTrue());
    }

    @Test
    void streamParsesChunksUsageAndDone() {
        String sse = """
                : keep-alive

                data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Hel"}}]}

                data: {"choices":[{"index":0,"delta":{"content":"lo"},"finish_reason":"stop"}]}

                data: {"choices":[],"usage":{"prompt_tokens":4,"completion_tokens":2}}

                data: [DONE]

                """;
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody(sse)));

        List<ObjectNode> chunks = new ArrayList<>();
        try (ProviderStream s = provider.stream(body(), opts())) {
            ObjectNode c;
            while ((c = s.next()) != null) {
                chunks.add(c);
            }
            assertThat(s.usage()).isEqualTo(new Usage(4, 2, false));
            assertThat(s.next()).isNull();
        }
        assertThat(chunks).hasSize(3);
        server.verify(postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.stream", equalTo("true")))
                .withRequestBody(matchingJsonPath("$.stream_options.include_usage", equalTo("true"))));
    }

    @Test
    void streamRejectedBeforeStartThrows() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(500).withBody("boom")));
        assertThatThrownBy(() -> provider.stream(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.retryable()).isTrue());
    }

    @Test
    void errorChunkMidStreamThrows() {
        String sse = """
                data: {"choices":[{"index":0,"delta":{"content":"Hi"}}]}

                data: {"error":{"message":"overloaded"}}

                """;
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody(sse)));

        try (ProviderStream s = provider.stream(body(), opts())) {
            assertThat(s.next()).isNotNull();
            assertThatThrownBy(s::next).isInstanceOfSatisfying(ProviderException.class,
                    e -> assertThat(e.getMessage()).contains("overloaded"));
        }
    }

    @Test
    void streamEndingWithoutDoneTerminatesCleanly() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withBody("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"x\"}}]}\n\n")));
        try (ProviderStream s = provider.stream(body(), opts())) {
            assertThat(s.next()).isNotNull();
            assertThat(s.next()).isNull();
            assertThat(s.usage()).isNull();
        }
    }

    // ---------------------------------------------------------------- bounded reads

    @Test
    void nonStreamingBodyThatStallsAfterHeadersTimesOut() {
        // Headers arrive at once; the body dribbles out over 3 s. The whole call must still give up.
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"choices\":[{\"index\":0,\"message\":{\"content\":\"slow\"}}]}")
                .withChunkedDribbleDelay(5, 3000)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> provider.chat(body(), new CallOptions(Duration.ofMillis(400), FaultPlan.NONE)))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.reason()).isEqualTo("timeout");
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
    }

    @Test
    void streamThatGoesQuietHitsTheIdleTimeout() {
        String sse = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"a\"}}]}\n\n"
                + "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"b\"}}]}\n\n";
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody(sse).withChunkedDribbleDelay(2, 4000)));
        var options = new CallOptions(Duration.ofSeconds(5), FaultPlan.NONE, Duration.ofMillis(300), Duration.ofMinutes(1));

        long start = System.nanoTime();
        try (ProviderStream s = provider.stream(body(), options)) {
            assertThatThrownBy(() -> {
                while (s.next() != null) {
                    // drain until the stall
                }
            }).isInstanceOfSatisfying(ProviderException.class, e -> {
                assertThat(e.retryable()).isTrue();
                assertThat(e.reason()).isEqualTo("timeout");
            });
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(3500));
    }

    @Test
    void streamIsCutOffAtTheMaximumDuration() {
        StringBuilder sse = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            sse.append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"x\"}}]}\n\n");
        }
        // A line every ~200 ms never trips the idle timeout, but the whole stream takes ~4 s.
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody(sse.toString()).withChunkedDribbleDelay(20, 4000)));
        var options = new CallOptions(Duration.ofSeconds(5), FaultPlan.NONE, Duration.ofSeconds(2), Duration.ofMillis(800));

        try (ProviderStream s = provider.stream(body(), options)) {
            assertThatThrownBy(() -> {
                while (s.next() != null) {
                    // drain until the cap
                }
            }).isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.reason()).isEqualTo("stream_too_long"));
        }
    }

    // ---------------------------------------------------------------- classification

    @Test
    void upstreamAuthAndNotFoundAreProviderFaultsSoRetryable() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(401)
                .withBody("{\"error\":{\"message\":\"API key not valid\"}}")));
        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.reason()).isEqualTo("upstream_auth_failed");
                });

        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(404)));
        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.reason()).isEqualTo("upstream_not_found");
                });

        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(422)));
        assertThatThrownBy(() -> provider.chat(body(), opts()))
                .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.retryable()).isFalse());
    }

    @Test
    void inBandErrorIsClassifiedByItsCode() {
        String sse = """
                data: {"error":{"code":503,"message":"The model is overloaded","status":"UNAVAILABLE"}}

                """;
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody(sse)));

        try (ProviderStream s = provider.stream(body(), opts())) {
            assertThatThrownBy(s::next).isInstanceOfSatisfying(ProviderException.class, e -> {
                assertThat(e.retryable()).isTrue();
                assertThat(e.status()).isEqualTo(503);
            });
        }
    }

    @Test
    void invalidStreamChunkIsRetryable() {
        server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/event-stream").withBody("data: {not json\n\n")));
        try (ProviderStream s = provider.stream(body(), opts())) {
            assertThatThrownBy(s::next).isInstanceOfSatisfying(ProviderException.class, e -> {
                assertThat(e.retryable()).isTrue();
                assertThat(e.reason()).isEqualTo("bad_stream");
            });
        }
    }

    @Test
    void aBrokenStreamIsReportedAtOnceEvenWhenTheReaderIsSlow() throws Exception {
        // More lines than the queue holds, then the connection drops before the promised length.
        byte[] lines = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"a\"}}]}\n\n".repeat(2000).getBytes();
        try (var socket = new java.net.ServerSocket(0)) {
            Thread.ofVirtual().start(() -> {
                try (var c = socket.accept()) {
                    c.getInputStream().read(new byte[8192]);
                    c.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: "
                            + (lines.length + 100) + "\r\n\r\n").getBytes());
                    c.getOutputStream().write(lines);
                } catch (java.io.IOException e) {
                    // the test fails on its own assertion
                }
            });
            var broken = new OpenAiCompatibleProvider("fake", "http://localhost:" + socket.getLocalPort() + "/v1/", "k",
                    HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(), mapper);
            var options = new CallOptions(Duration.ofSeconds(5), FaultPlan.NONE, Duration.ofSeconds(3), Duration.ofMinutes(1));
            try (ProviderStream s = broken.stream(body(), options)) {
                Thread.sleep(500); // the reader is busy while the queue fills and the connection drops
                assertThatThrownBy(() -> {
                    while (s.next() != null) {
                        // drain
                    }
                }).isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.reason()).isNotEqualTo("timeout"));
            }
        }
    }
}
