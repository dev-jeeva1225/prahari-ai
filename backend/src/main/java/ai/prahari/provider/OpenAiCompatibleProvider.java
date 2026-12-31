package ai.prahari.provider;

import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
 *
 * <p>Every wait is bounded. {@code HttpRequest.timeout} only covers the response headers, so a
 * non-streaming call also bounds the whole body read, and a stream is read on its own virtual
 * thread so the consumer can give up after {@link CallOptions#streamIdleTimeout()} without a line
 * or after {@link CallOptions#maxStreamDuration()} in total.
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
        // ofString completes only after the whole body is read, so the deadline covers headers and body.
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
            SseStream errorStream = new SseStream(response.body(), options);
            StringBuilder errorBody = new StringBuilder();
            try (errorStream) {
                for (int i = 0; i < 50; i++) {
                    String line = errorStream.take();
                    if (line == null) {
                        break;
                    }
                    errorBody.append(line).append('\n');
                }
            } catch (ProviderException e) {
                // a stalled or broken error body: classify by status alone
            }
            throw errorFor(response.statusCode(), errorBody.toString(), response);
        }
        return new SseStream(response.body(), options);
    }

    private <T> HttpResponse<T> send(ObjectNode payload, CallOptions options, HttpResponse.BodyHandler<T> handler) {
        HttpRequest request = HttpRequest.newBuilder(chatUri)
                .timeout(options.timeout())
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", payload.path("stream").asBoolean(false) ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                .build();
        CompletableFuture<HttpResponse<T>> future = http.sendAsync(request, handler);
        try {
            return future.get(options.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw ProviderException.timeout(name, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof HttpTimeoutException) {
                throw ProviderException.timeout(name, cause);
            }
            throw ProviderException.connection(name, cause);
        } catch (InterruptedException e) {
            future.cancel(true);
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

    /**
     * Parses "data: {...}" server-sent event lines into chunk objects.
     *
     * <p>A blocking read on the response body cannot be timed out, so a reader virtual thread moves
     * lines into a small bounded queue and {@link #next()} polls it with a deadline. On close or
     * timeout the body is closed and the reader is interrupted.
     */
    private final class SseStream implements ProviderStream {

        private static final Object END = new Object();

        private final Stream<String> lines;
        private final BlockingQueue<Object> queue = new ArrayBlockingQueue<>(64);
        private final Thread reader;
        private final long idleNanos;
        private final long deadlineNanos;
        private Usage usage;
        private volatile boolean done;

        SseStream(Stream<String> lines, CallOptions options) {
            this.lines = lines;
            this.idleNanos = options.streamIdleTimeout().toNanos();
            this.deadlineNanos = System.nanoTime() + options.maxStreamDuration().toNanos();
            this.reader = Thread.ofVirtual().name("sse-" + name).start(this::pump);
        }

        private void pump() {
            try {
                Iterator<String> iterator = lines.iterator();
                while (iterator.hasNext()) {
                    queue.put(iterator.next());
                }
                queue.put(END);
            } catch (InterruptedException e) {
                // closed by the consumer
            } catch (RuntimeException e) {
                if (!done) {
                    try {
                        // Waits for room like every line does: with a slow client the queue is full, and
                        // a dropped error would show up only as an idle timeout.
                        queue.put(e);
                    } catch (InterruptedException closed) {
                        // closed by the consumer
                    }
                }
            }
        }

        @Override
        public ObjectNode next() {
            if (done) {
                return null;
            }
            try {
                while (true) {
                    String line = take();
                    if (line == null) {
                        done = true;
                        return null;
                    }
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
                        throw inBandError(chunk.get("error"), data);
                    }
                    Usage u = Usage.fromJson(chunk.get("usage"));
                    if (u != null) {
                        usage = u;
                    }
                    return chunk;
                }
            } catch (JacksonException e) {
                close();
                throw new ProviderException(name, 502, true, "bad_stream", name + " sent an invalid stream chunk", null, e);
            } catch (ProviderException e) {
                close();
                throw e;
            }
        }

        /** Next raw line, or null at the end of the body. Throws a retryable timeout when the upstream stalls. */
        String take() {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                throw tooLong();
            }
            Object item;
            try {
                item = queue.poll(Math.min(idleNanos, remaining), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw ProviderException.connection(name, e);
            }
            if (item == null) {
                throw System.nanoTime() - deadlineNanos >= 0 ? tooLong() : ProviderException.timeout(name, null);
            }
            if (item == END) {
                return null;
            }
            if (item instanceof UncheckedIOException e) {
                throw new ProviderException(name, 502, true, "stream_interrupted", name + " stream was interrupted", null, e);
            }
            if (item instanceof RuntimeException e) {
                throw new ProviderException(name, 502, true, "stream_interrupted", name + " stream failed", null, e);
            }
            return (String) item;
        }

        private ProviderException tooLong() {
            return new ProviderException(name, 504, true, "stream_too_long",
                    name + " stream exceeded the maximum duration", null, null);
        }

        /** An error event inside a 200 stream, e.g. Gemini's {"error":{"code":503,...}} when overloaded. */
        private ProviderException inBandError(JsonNode error, String data) {
            String message = name + " stream error: " + extractMessage(data);
            int status = statusOf(error, "code");
            if (status == 0) {
                status = statusOf(error, "status");
            }
            return status != 0
                    ? ProviderException.fromStatus(name, status, message, null)
                    : new ProviderException(name, 502, true, "stream_error", message, null, null);
        }

        private static int statusOf(JsonNode error, String field) {
            JsonNode v = error != null ? error.get(field) : null;
            if (v != null && v.canConvertToInt() && v.intValue() >= 400 && v.intValue() < 600) {
                return v.intValue();
            }
            return 0;
        }

        @Override
        public Usage usage() {
            return usage;
        }

        @Override
        public void close() {
            done = true;
            reader.interrupt();
            try {
                lines.close();
            } catch (RuntimeException ignored) {
                // the body is already broken
            }
            queue.clear();
        }
    }
}
