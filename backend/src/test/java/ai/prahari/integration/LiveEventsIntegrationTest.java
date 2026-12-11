package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

class LiveEventsIntegrationTest extends IntegrationTestBase {

    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient viewer = HttpClient.newBuilder().cookieHandler(cookies).build();

    private void demoLogin() throws Exception {
        viewer.send(HttpRequest.newBuilder(URI.create(url("/api/v1/auth/csrf"))).build(),
                HttpResponse.BodyHandlers.discarding());
        String csrf = cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue();
        var r = viewer.send(HttpRequest.newBuilder(URI.create(url("/api/v1/auth/demo")))
                .header("X-XSRF-TOKEN", csrf)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private CompletableFuture<HttpResponse<Stream<String>>> openStream() {
        return viewer.sendAsync(HttpRequest.newBuilder(URI.create(url("/api/v1/events/stream")))
                .header("Accept", "text/event-stream").build(), HttpResponse.BodyHandlers.ofLines());
    }

    @Test
    void dashboardReceivesContentFreeSummariesAndExtraStreamsGet429() throws Exception {
        demoLogin();
        List<HttpResponse<Stream<String>>> open = new ArrayList<>();
        try {
            HttpResponse<Stream<String>> first = openStream().get(10, TimeUnit.SECONDS);
            open.add(first);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(first.headers().firstValue("x-accel-buffering")).hasValue("no");
            Iterator<String> lines = first.body().iterator();
            assertThat(lines.next()).isEqualTo("event:ready");

            var reply = chat(key().plaintext(), userMessage("My Aadhaar is " + AADHAAR + ", status?", false));
            assertThat(reply.statusCode()).isEqualTo(200);
            String requestId = reply.headers().firstValue("x-prahari-request-id").orElseThrow();

            JsonNode event = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (event == null && System.nanoTime() < deadline) {
                String line = lines.next();
                if (line.startsWith("data:") && line.contains(requestId)) {
                    event = mapper.readTree(line.substring("data:".length()));
                }
            }
            assertThat(event).isNotNull();
            assertThat(event.path("requestId").asString()).isEqualTo(requestId);
            assertThat(event.path("redactionCounts").path("AADHAAR").asInt()).isEqualTo(1);
            assertThat(event.has("promptRedacted")).isFalse();
            assertThat(event.has("responseRedacted")).isFalse();
            assertThat(event.has("apiKeyId")).isFalse();

            for (int i = 1; i < 20; i++) {
                HttpResponse<Stream<String>> r = openStream().get(10, TimeUnit.SECONDS);
                open.add(r);
                assertThat(r.statusCode()).isEqualTo(200);
            }
            HttpResponse<Stream<String>> extra = openStream().get(10, TimeUnit.SECONDS);
            open.add(extra);
            assertThat(extra.statusCode()).isEqualTo(429);
        } finally {
            open.forEach(r -> r.body().close());
        }
    }
}
