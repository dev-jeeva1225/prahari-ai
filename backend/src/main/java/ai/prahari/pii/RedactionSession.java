package ai.prahari.pii;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redaction state for one request. The same value always maps to the same placeholder
 * (for example {@code [AADHAAR_1]}) so the model can still refer to it consistently.
 * The placeholder-to-value map lives only in memory for the lifetime of the request.
 */
public final class RedactionSession {

    /** Matches any placeholder this class can produce. */
    public static final Pattern PLACEHOLDER = Pattern.compile("\\[(EMAIL|AADHAAR|PAN|CARD|UPI|IFSC|PHONE)_(\\d{1,4})]");

    /** Longest possible placeholder, e.g. "[AADHAAR_9999]". Bounds the streaming hold-back. */
    public static final int MAX_PLACEHOLDER_LENGTH = "[AADHAAR_9999]".length();

    private final Set<PiiType> enabled;
    private final Map<String, String> valueToPlaceholder = new HashMap<>();
    private final Map<String, String> placeholderToValue = new LinkedHashMap<>();
    private final Map<PiiType, Integer> counters = new EnumMap<>(PiiType.class);

    public RedactionSession(Set<PiiType> enabled) {
        this.enabled = enabled;
    }

    /** Replaces every detected value in {@code text} with its placeholder. */
    public String redact(String text) {
        List<PiiDetector.Match> matches = PiiDetector.detect(text, enabled);
        if (matches.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (PiiDetector.Match m : matches) {
            out.append(text, cursor, m.start());
            out.append(placeholderFor(m.type(), m.value()));
            cursor = m.end();
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private String placeholderFor(PiiType type, String value) {
        String key = type.name() + '\u0000' + normalize(type, value);
        return valueToPlaceholder.computeIfAbsent(key, k -> {
            int n = counters.merge(type, 1, Integer::sum);
            String placeholder = "[" + type.name() + "_" + n + "]";
            placeholderToValue.put(placeholder, value);
            return placeholder;
        });
    }

    private static String normalize(PiiType type, String value) {
        return switch (type) {
            case AADHAAR, CARD, PHONE -> PiiDetector.digitsOnly(value);
            case EMAIL, UPI, PAN, IFSC -> value.toLowerCase();
        };
    }

    /** Puts the original values back. Unknown placeholders are left unchanged. */
    public String restore(String text) {
        if (text == null || placeholderToValue.isEmpty() || text.indexOf('[') < 0) {
            return text;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            String original = placeholderToValue.get(m.group());
            m.appendReplacement(out, Matcher.quoteReplacement(original != null ? original : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    public boolean hasRedactions() {
        return !placeholderToValue.isEmpty();
    }

    /** Number of distinct values redacted, per type. Never contains the values themselves. */
    public Map<PiiType, Integer> counts() {
        return Map.copyOf(counters);
    }

    public int totalCount() {
        return counters.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** A streaming restorer bound to this session's map. */
    public StreamingRestorer streamingRestorer() {
        return new StreamingRestorer(this);
    }
}
