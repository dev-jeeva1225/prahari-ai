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
