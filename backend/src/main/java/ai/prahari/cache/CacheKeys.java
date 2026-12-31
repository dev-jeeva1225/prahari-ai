package ai.prahari.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.Json;

/**
 * Builds cache keys from an (already redacted) chat request.
 *
 * <ul>
 *   <li><b>Scope</b>: everything except the final user message's text: model alias, earlier turns
 *       (role, content, name, tool calls), the final message's name, and the parameters that change
 *       output. Semantic lookups only compare entries within the same scope, so a different system
 *       prompt or conversation history can never produce a hit.</li>
 *   <li><b>Exact key</b>: scope plus the final user message with whitespace normalized. Line breaks
 *       and indentation are kept, because they carry meaning in code and YAML.</li>
 * </ul>
 *
 * <p>Temperature: a request without {@code temperature} expresses no preference and stays cacheable;
 * an explicit temperature above the policy limit asks for varied output and bypasses the cache.
 */
public final class CacheKeys {

    /**
     * Top-level fields that are left out of the key: keyed separately, or without effect on the
     * answer. Every other field goes upstream unchanged and may change the output, including
     * parameters of one provider that Prahari does not know, so it belongs in the key.
     */
    private static final Set<String> NEUTRAL_PARAMS = Set.of(
            "messages", "model", "stream", "stream_options", "user", "metadata", "store", "n", "service_tier",
            "safety_identifier", "prompt_cache_key");

    private static final Pattern INLINE_SPACE = Pattern.compile("[ \\t\\u00A0]+");

    public record Keys(String scopeHash, String exactHash, String finalUserMessage) {
    }

    private CacheKeys() {
    }

    public static Keys of(String modelAlias, ObjectNode request, ObjectMapper mapper) {
        ArrayNode messages = (ArrayNode) request.get("messages");
        JsonNode last = messages.get(messages.size() - 1);
        String finalUser = normalize(contentOf(last));

        ObjectNode scope = mapper.createObjectNode();
        scope.put("model", modelAlias);
        ArrayNode history = scope.putArray("history");
        for (int i = 0; i < messages.size() - 1; i++) {
            JsonNode m = messages.get(i);
            ObjectNode h = history.addObject();
            h.put("role", Json.text(m, "role"));
            h.put("content", normalize(contentOf(m)));
            copyIfPresent(m, h, "name");
            copyIfPresent(m, h, "tool_calls");
            copyIfPresent(m, h, "tool_call_id");
            copyIfPresent(m, h, "function_call");
        }
        copyIfPresent(last, scope, "name");
        ObjectNode params = scope.putObject("params");
        // Sorted, so the order in which a client writes its fields does not matter.
        for (String p : new TreeSet<>(request.propertyNames())) {
            if (!NEUTRAL_PARAMS.contains(p)) {
                params.set(p, request.get(p));
            }
        }
        String scopeHash = sha256(mapper.writeValueAsString(scope));
        String exactHash = sha256(scopeHash + "\n" + finalUser);
        return new Keys(scopeHash, exactHash, finalUser);
    }

    private static void copyIfPresent(JsonNode from, ObjectNode to, String field) {
        JsonNode v = from.get(field);
        if (v != null && !v.isNull()) {
            to.set(field, v);
        }
    }

    /** Reasons a request may not be cached, or null when it may. */
    public static String ineligibilityReason(ObjectNode request, double maxTemperature) {
        Double temperature = Json.doubleValue(request, "temperature");
        if (temperature != null && temperature > maxTemperature) {
            return "temperature_above_" + maxTemperature;
        }
        if (request.has("tools") || request.has("functions") || request.has("tool_choice")) {
            return "tools_present";
        }
        if (Json.intValue(request, "n", 1) != 1) {
            return "multiple_choices";
        }
        if (Json.bool(request, "logprobs")) {
            return "logprobs_requested";
        }
        JsonNode messages = request.get("messages");
        JsonNode last = messages.get(messages.size() - 1);
        if (!"user".equals(Json.text(last, "role"))) {
            return "last_message_not_user";
        }
        // Images or audio anywhere in the conversation are not part of the key, so they rule out caching.
        for (JsonNode message : messages) {
            JsonNode content = message.get("content");
            if (content != null && content.isArray()) {
                for (JsonNode part : content) {
                    if (!"text".equals(Json.text(part, "type"))) {
                        return "non_text_content";
                    }
                }
            }
        }
        return null;
    }

    static String contentOf(JsonNode message) {
        JsonNode content = message.get("content");
        if (content == null || content.isNull()) {
            return "";
        }
        if (content.isString()) {
            return content.stringValue();
        }
        StringBuilder sb = new StringBuilder();
        if (content.isArray()) {
            for (JsonNode part : content) {
                String t = Json.text(part, "text");
                if (t != null) {
                    sb.append(t).append('\n');
                }
            }
        }
        return sb.toString();
    }

    /**
     * Trims the ends, normalizes line endings and collapses runs of spaces inside a line.
     * Leading indentation and line breaks are kept.
     */
    static String normalize(String s) {
        String[] lines = s.strip().replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].stripTrailing();
            int indent = 0;
            while (indent < line.length() && (line.charAt(indent) == ' ' || line.charAt(indent) == '\t')) {
                indent++;
            }
            if (i > 0) {
                out.append('\n');
            }
            out.append(line, 0, indent).append(INLINE_SPACE.matcher(line.substring(indent)).replaceAll(" "));
        }
        return out.toString();
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
