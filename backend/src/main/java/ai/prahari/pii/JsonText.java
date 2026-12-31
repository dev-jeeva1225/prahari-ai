package ai.prahari.pii;

/** Escapes and unescapes the inside of a JSON string, with the JDK only. */
final class JsonText {

    private JsonText() {
    }

    static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        out.append(String.format("\\u%04x", (int) ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        return out.toString();
    }

    /**
     * A copy of the same length for detection, where the escapes {@code \\n}, {@code \\r} and {@code \\t} are
     * whitespace. Otherwise their letter reads as part of the next word: {@code me\\nbob@example.com}.
     */
    static String breaksAsSpaces(String json) {
        if (json.indexOf('\\') < 0) {
            return json;
        }
        char[] out = json.toCharArray();
        for (int i = 0; i + 1 < out.length; i++) {
            if (out[i] != '\\') {
                continue;
            }
            char next = out[i + 1];
            if (next == 'n' || next == 'r' || next == 't') {
                out[i] = ' ';
                out[i + 1] = next == 'n' ? '\n' : ' ';
            }
            i++; // the escaped character is not the start of another escape
        }
        return new String(out);
    }

    /** Text to run detection on, and for each of its positions (and its end) the position in the JSON text. */
    record Detectable(String text, int[] positions) {
        int position(int i) {
            return positions == null ? i : positions[i];
        }
    }

    /**
     * {@link #breaksAsSpaces} plus decoded {@code \\uXXXX} escapes, which clients such as Python's
     * {@code json.dumps} write for every non-ASCII character. Left alone, the hex digits read as part of
     * the value next to them. Quotes, backslashes and control characters stay escaped, because they mark
     * where a JSON string ends.
     */
    static Detectable detectable(String json) {
        String spaced = breaksAsSpaces(json);
        if (!json.contains("\\u")) {
            return new Detectable(spaced, null);
        }
        StringBuilder out = new StringBuilder(json.length());
        int[] positions = new int[json.length() + 1];
        int i = 0;
        while (i < json.length()) {
            positions[out.length()] = i;
            int code = json.charAt(i) == '\\' ? unicodeEscape(json, i) : -1;
            if (code >= 0x20 && code != '"' && code != '\\') {
                out.append((char) code);
                i += 6;
            } else if (json.charAt(i) == '\\' && i + 1 < json.length()) {
                out.append(spaced, i, i + 2); // another escape: both characters, so "\\\\u" is not read as one
                positions[out.length() - 1] = i + 1;
                i += 2;
            } else {
                out.append(spaced.charAt(i++));
            }
        }
        positions[out.length()] = json.length();
        return new Detectable(out.toString(), positions);
    }

    /** The character of the {@code \\uXXXX} escape at {@code at}, or -1 when there is none. */
    private static int unicodeEscape(String s, int at) {
        if (at + 6 > s.length() || s.charAt(at + 1) != 'u') {
            return -1;
        }
        int code = 0;
        for (int i = at + 2; i < at + 6; i++) {
            int digit = Character.digit(s.charAt(i), 16);
            if (digit < 0 || s.charAt(i) > 'f') {
                return -1;
            }
            code = code * 16 + digit;
        }
        return code;
    }

    /** The text that {@code s} stands for, or null when it is not the inside of one JSON string. */
    static String unescape(String s) {
        if (s.indexOf('"') < 0 && s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"') {
                return null;
            }
            if (ch != '\\') {
                out.append(ch);
                continue;
            }
            if (++i == s.length()) {
                return null;
            }
            switch (s.charAt(i)) {
                case '"' -> out.append('"');
                case '\\' -> out.append('\\');
                case '/' -> out.append('/');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (i + 4 >= s.length() || !s.substring(i + 1, i + 5).matches("[0-9A-Fa-f]{4}")) {
                        return null;
                    }
                    out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> {
                    return null;
                }
            }
        }
        return out.toString();
    }
}
