package ai.prahari.provider;

import tools.jackson.databind.JsonNode;

import ai.prahari.common.Json;

/** Token usage reported by a provider (or estimated when the provider omits it). */
public record Usage(int promptTokens, int completionTokens, boolean estimated) {

    public static final Usage NONE = new Usage(0, 0, false);

    public int total() {
        return promptTokens + completionTokens;
    }

    /** Reads an OpenAI {@code usage} object; returns null when absent. */
    public static Usage fromJson(JsonNode usage) {
        if (usage == null || !usage.isObject()) {
            return null;
        }
        return new Usage(Json.intValue(usage, "prompt_tokens", 0), Json.intValue(usage, "completion_tokens", 0), false);
    }

    /** Rough token estimate (about 4 characters per token for English text). */
    public static int estimateTokens(String text) {
        return text == null || text.isEmpty() ? 0 : Math.max(1, (text.length() + 3) / 4);
    }
}
