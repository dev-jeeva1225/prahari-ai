package ai.prahari.provider;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.stream.Stream;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.Json;

/**
 * Adapter for any API that implements OpenAI chat completions: Gemini's OpenAI endpoint,
 * Groq, OpenAI itself, Ollama, Together, and others. Uses the JDK HTTP client, which streams
 * server-sent events line by line without extra dependencies.
 */
public class OpenAiCompatibleProvider implements LlmProvider {

    private final String name;
    private final URI chatUri;
    private final String apiKey;
    private final HttpClient http;
    private final ObjectMapper mapper;

    public OpenAiCompatibleProvider(String name, String baseUrl, String apiKey, HttpClient http, ObjectMapper mapper) {
        this.name = name;
        this.chatUri = URI.create(baseUrl.replaceAll("/+$", "") + "/chat/completions");
        this.apiKey = apiKey;
        this.http = http;
        this.mapper = mapper;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public ProviderResponse chat(ObjectNode body, CallOptions options) {
        ObjectNode payload = body.deepCopy();
        payload.put("stream", false);
        HttpResponse<String> response = send(payload, options, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw errorFor(response.statusCode(), response.body(), response);
        }
        try {
            ObjectNode json = (ObjectNode) mapper.readTree(response.body());
            Usage usage = Usage.fromJson(json.get("usage"));
            return new ProviderResponse(json, usage != null ? usage : Usage.NONE);
        } catch (JacksonException | ClassCastException e) {
            throw new ProviderException(name, 502, true, "bad_response", name + " returned invalid JSON", null, e);
        }
    }

    @Override
    public ProviderStream stream(ObjectNode body, CallOptions options) {
        ObjectNode payload = body.deepCopy();
        payload.put("stream", true);
        ObjectNode streamOptions = payload.has("stream_options") && payload.get("stream_options").isObject()
                ? (ObjectNode) payload.get("stream_options")
                : payload.putObject("stream_options");
        streamOptions.put("include_usage", true);

        HttpResponse<Stream<String>> response = send(payload, options, HttpResponse.BodyHandlers.ofLines());
        if (response.statusCode() / 100 != 2) {
            String errorBody;
            try (Stream<String> lines = response.body()) {
                errorBody = String.join("\n", lines.limit(50).toList());
            }
            throw errorFor(response.statusCode(), errorBody, response);
        }
        return new SseStream(response.body());
    }

    private <T> HttpResponse<T> send(ObjectNode payload, CallOptions options, HttpResponse.BodyHandler<T> handler) {
        HttpRequest request = HttpRequest.newBuilder(chatUri)
                .timeout(options.timeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", payload.path("stream").asBoolean(false) ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                .build();
        try {
            return http.send(request, handler);
        } catch (HttpTimeoutException e) {
            throw ProviderException.timeout(name, e);
        } catch (ConnectException e) {
            throw ProviderException.connection(name, e);
        } catch (IOException e) {
            throw ProviderException.connection(name, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.connection(name, e);
        }
    }

    private ProviderException errorFor(int status, String body, HttpResponse<?> response) {
        Duration retryAfter = response.headers().firstValue("retry-after")
                .flatMap(OpenAiCompatibleProvider::parseSeconds)
                .orElse(null);
        String message = extractMessage(body);
        return ProviderException.fromStatus(name, status, name + " returned " + status + ": " + message, retryAfter);
    }

    private String extractMessage(String body) {
        if (body == null || body.isBlank()) {
            return "(empty body)";
        }
        try {
            JsonNode json = mapper.readTree(body);
            JsonNode error = json.isArray() && !json.isEmpty() ? json.get(0).get("error") : json.get("error");
            String msg = Json.text(error, "message");
            if (msg != null) {
                return truncate(msg);
            }
        } catch (JacksonException ignored) {
            // fall through to raw text
        }
        return truncate(body);
    }

    private static String truncate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    private static java.util.Optional<Duration> parseSeconds(String value) {
        try {
            return java.util.Optional.of(Duration.ofSeconds(Long.parseLong(value.trim())));
        } catch (NumberFormatException e) {
            return java.util.Optional.empty();
        }
    }

    /** Parses "data: {...}" server-sent event lines into chunk objects. */
    private final class SseStream implements ProviderStream {

        private final Stream<String> lines;
        private final Iterator<String> iterator;
        private Usage usage;
        private boolean done;

        SseStream(Stream<String> lines) {
            this.lines = lines;
            this.iterator = lines.iterator();
        }

        @Override
        public ObjectNode next() {
            if (done) {
                return null;
            }
            try {
                while (iterator.hasNext()) {
                    String line = iterator.next();
                    if (!line.startsWith("data:")) {
                        continue; // comments, event names, blank separators
                    }
                    String data = line.substring(5).trim();
                    if (data.equals("[DONE]")) {
                        done = true;
                        return null;
                    }
                    JsonNode node = mapper.readTree(data);
                    if (!(node instanceof ObjectNode chunk)) {
                        continue;
                    }
                    if (chunk.has("error")) {
                        throw new ProviderException(name, 502, false, "stream_error",
                                name + " stream error: " + extractMessage(data), null, null);
                    }
                    Usage u = Usage.fromJson(chunk.get("usage"));
                    if (u != null) {
                        usage = u;
                    }
                    return chunk;
                }
                done = true;
                return null;
            } catch (JacksonException e) {
                throw new ProviderException(name, 502, false, "bad_stream", name + " sent an invalid stream chunk", null, e);
            } catch (java.io.UncheckedIOException e) {
                throw new ProviderException(name, 502, false, "stream_interrupted", name + " stream was interrupted", null, e);
            }
        }

        @Override
        public Usage usage() {
            return usage;
        }

        @Override
        public void close() {
            lines.close();
        }
    }
}
