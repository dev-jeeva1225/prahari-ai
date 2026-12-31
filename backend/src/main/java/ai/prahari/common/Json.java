package ai.prahari.common;

import tools.jackson.databind.JsonNode;

/** Null-safe helpers for reading the OpenAI JSON shapes. */
public final class Json {

    private Json() {
    }

    public static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v != null && v.isString() ? v.stringValue() : null;
    }

    public static int intValue(JsonNode node, String field, int fallback) {
        if (node == null) {
            return fallback;
        }
        JsonNode v = node.get(field);
        if (v == null || !v.isNumber()) {
            return fallback;
        }
        // intValue() throws on 512.5 or 3000000000; a cast truncates or saturates instead.
        return v.isIntegralNumber() && v.canConvertToInt() ? v.intValue() : (int) v.numberValue().doubleValue();
    }

    public static Double doubleValue(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v != null && v.isNumber() ? v.doubleValue() : null;
    }

    public static boolean bool(JsonNode node, String field) {
        if (node == null) {
            return false;
        }
        JsonNode v = node.get(field);
        return v != null && v.isBoolean() && v.booleanValue();
    }
}
