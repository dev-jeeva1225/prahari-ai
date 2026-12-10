package ai.prahari.provider;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.Json;
import ai.prahari.pii.RedactionSession;

/**
 * An in-process stand-in for a real LLM API. It has realistic latency and streaming speed,
 * honours request-scoped fault injection, and answers deterministically, so the public demo
 * and load tests never spend real provider quota. Responses echo any PII placeholders from
 * the prompt, which makes the redact-and-restore round trip visible in the demo.
 */
public class SimulatedProvider implements LlmProvider {

    private final String name;
    private final Duration baseLatency;
    private final Duration perTokenDelay;
    private final ObjectMapper mapper;

    public SimulatedProvider(String name, Duration baseLatency, Duration perTokenDelay, ObjectMapper mapper) {
        this.name = name;
        this.baseLatency = baseLatency;
        this.perTokenDelay = perTokenDelay;
        this.mapper = mapper;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public ProviderResponse chat(ObjectNode body, CallOptions options) {
        failIfPlanned(options);
        sleep(jitter(baseLatency));
        String prompt = lastUserMessage(body);
        String answer = answerFor(prompt);
        String model = Json.text(body, "model");
        Usage usage = new Usage(promptTokens(body), Usage.estimateTokens(answer), false);

        ObjectNode response = mapper.createObjectNode();
        response.put("id", "chatcmpl-sim-" + Long.toHexString(ThreadLocalRandom.current().nextLong()));
        response.put("object", "chat.completion");
        response.put("created", Instant.now().getEpochSecond());
        response.put("model", model);
        ObjectNode choice = response.putArray("choices").addObject();
        choice.put("index", 0);
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        message.put("content", answer);
        choice.put("finish_reason", "stop");
        ObjectNode u = response.putObject("usage");
        u.put("prompt_tokens", usage.promptTokens());
        u.put("completion_tokens", usage.completionTokens());
        u.put("total_tokens", usage.total());
        return new ProviderResponse(response, usage);
    }

    @Override
    public ProviderStream stream(ObjectNode body, CallOptions options) {
        failIfPlanned(options);
        sleep(jitter(baseLatency.dividedBy(2)));
        String answer = answerFor(lastUserMessage(body));
        String model = Json.text(body, "model");
        String id = "chatcmpl-sim-" + Long.toHexString(ThreadLocalRandom.current().nextLong());
        long created = Instant.now().getEpochSecond();
        List<String> pieces = splitIntoTokens(answer);
        Usage usage = new Usage(promptTokens(body), Usage.estimateTokens(answer), false);

        return new ProviderStream() {
            private int index = -1;
            private boolean usageSent;

            @Override
            public ObjectNode next() {
                index++;
                if (index < pieces.size()) {
                    if (index > 0) {
                        sleep(perTokenDelay);
                    }
                    ObjectNode chunk = baseChunk(id, created, model);
                    ObjectNode choice = (ObjectNode) chunk.get("choices").get(0);
                    ObjectNode delta = choice.putObject("delta");
                    if (index == 0) {
                        delta.put("role", "assistant");
                    }
                    delta.put("content", pieces.get(index));
                    choice.putNull("finish_reason");
                    return chunk;
                }
                if (index == pieces.size()) {
                    ObjectNode chunk = baseChunk(id, created, model);
                    ObjectNode choice = (ObjectNode) chunk.get("choices").get(0);
                    choice.putObject("delta");
                    choice.put("finish_reason", "stop");
                    return chunk;
                }
                if (!usageSent) {
                    usageSent = true;
                    ObjectNode chunk = mapper.createObjectNode();
                    chunk.put("id", id);
                    chunk.put("object", "chat.completion.chunk");
                    chunk.put("created", created);
                    chunk.put("model", model);
                    chunk.putArray("choices");
                    ObjectNode u = chunk.putObject("usage");
                    u.put("prompt_tokens", usage.promptTokens());
                    u.put("completion_tokens", usage.completionTokens());
                    u.put("total_tokens", usage.total());
                    return chunk;
                }
                return null;
            }

            @Override
            public Usage usage() {
                return usageSent ? usage : null;
            }

            @Override
            public void close() {
                // nothing to release
            }
        };
    }

    private ObjectNode baseChunk(String id, long created, String model) {
        ObjectNode chunk = mapper.createObjectNode();
        chunk.put("id", id);
        chunk.put("object", "chat.completion.chunk");
        chunk.put("created", created);
        chunk.put("model", model);
        ArrayNode choices = chunk.putArray("choices");
        choices.addObject().put("index", 0);
        return chunk;
    }

    private void failIfPlanned(CallOptions options) {
        if (options.faultPlan().fails(name)) {
            sleep(Duration.ofMillis(150));
            int status = options.faultPlan().status() > 0 ? options.faultPlan().status() : 503;
            throw ProviderException.fromStatus(name, status, name + " returned " + status + ": simulated outage", null);
        }
    }

    static String lastUserMessage(JsonNode body) {
        JsonNode messages = body.get("messages");
        if (messages == null || !messages.isArray()) {
            return "";
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            JsonNode m = messages.get(i);
            if ("user".equals(Json.text(m, "role"))) {
                return contentText(m.get("content"));
            }
        }
        return "";
    }

    /** Content may be a string or an array of parts ({@code {"type":"text","text":...}}). */
    static String contentText(JsonNode content) {
        if (content == null) {
            return "";
        }
        if (content.isString()) {
            return content.stringValue();
        }
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                String t = Json.text(part, "text");
                if (t != null) {
                    sb.append(t);
                }
            }
            return sb.toString();
        }
        return "";
    }

    private static int promptTokens(JsonNode body) {
        int total = 0;
        JsonNode messages = body.get("messages");
        if (messages != null) {
            for (JsonNode m : messages) {
                total += Usage.estimateTokens(contentText(m.get("content"))) + 4;
            }
        }
        return total;
    }

    static String answerFor(String prompt) {
        String p = prompt.toLowerCase(Locale.ROOT);
        Set<String> placeholders = new LinkedHashSet<>();
        Matcher m = RedactionSession.PLACEHOLDER.matcher(prompt);
        while (m.find()) {
            placeholders.add(m.group());
        }
        String answer;
        if (p.contains("upi pin") || (p.contains("pin") && p.contains("reset"))) {
            answer = "To reset your UPI PIN, open Profile, then Bank accounts, and choose Reset UPI PIN. "
                    + "Keep your debit card handy: you need its last 6 digits and expiry date, and we will send an OTP.";
        } else if (p.contains("limit")) {
            answer = "The daily UPI limit is ₹1,00,000. On a new device, transfers are limited to ₹5,000 for the first 24 hours "
                    + "to keep your account safe.";
        } else if (p.contains("charged twice") || p.contains("double") || p.contains("deducted")) {
            answer = "Sorry about that. If the payment failed or was charged twice, the extra amount is refunded automatically "
                    + "within 5 working days. If it has not arrived by then, raise a dispute from the transaction screen.";
        } else if (p.contains("otp") || p.contains("cvv")) {
            answer = "Please never share your OTP, CVV or UPI PIN with anyone, including our support team. "
                    + "We will never ask for them. If someone did, block your card from the app and raise a ticket.";
        } else if (p.contains("password")) {
            answer = "To reset your password, open Settings, choose Security, then select Reset password. "
                    + "We will send a one-time link to your registered email. The link expires in 15 minutes.";
        } else if (p.contains("refund")) {
            answer = "Refunds are processed within 5 to 7 working days after approval. "
                    + "You can track the status under Orders, then Refunds.";
        } else if (p.contains("transfer") || p.contains("send money") || p.contains("₹")) {
            answer = "I can help with that transfer. Please confirm the amount and the recipient in the app; "
                    + "transfers above the daily limit need an extra OTP check.";
        } else if (p.contains("kyc") || p.contains("aadhaar") || p.contains("pan")) {
            answer = "Your KYC details are received. Verification usually finishes within 24 hours, "
                    + "and you will get a notification when it is complete.";
        } else {
            String excerpt = prompt.length() > 80 ? prompt.substring(0, 80) + "..." : prompt;
            answer = "Here is a short answer to \"" + excerpt.strip() + "\": this is a simulated response "
                    + "from Prahari's demo provider, used so the public demo never spends real API quota.";
        }
        if (!placeholders.isEmpty()) {
            answer += " For reference, I used these details: " + String.join(", ", placeholders) + ".";
        }
        return answer;
    }

    private static List<String> splitIntoTokens(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == ' ') {
                out.add(text.substring(start, i));
                start = i;
            }
        }
        return out;
    }

    private static Duration jitter(Duration base) {
        long ms = base.toMillis();
        if (ms <= 0) {
            return Duration.ZERO;
        }
        long spread = ms / 5;
        return Duration.ofMillis(ms - spread + ThreadLocalRandom.current().nextLong(2 * spread + 1));
    }

    private static void sleep(Duration d) {
        if (d.isZero() || d.isNegative()) {
            return;
        }
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
