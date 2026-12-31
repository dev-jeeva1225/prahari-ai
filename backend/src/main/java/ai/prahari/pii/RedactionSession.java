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
 *
 * <p>Text that already looks like a placeholder is neutralized before redaction (a zero-width
 * space goes after the '['), so a caller who types {@code [PHONE_1]} cannot make the restore
 * step print a phone number that was masked elsewhere in the conversation.
 */
public final class RedactionSession {

    /** Matches any placeholder this class can produce. */
    public static final Pattern PLACEHOLDER = Pattern.compile("\\[("
            + java.util.Arrays.stream(PiiType.values()).map(Enum::name).collect(java.util.stream.Collectors.joining("|"))
            + ")_(\\d{1,6})]");

    /**
     * Longest possible placeholder, e.g. "[AADHAAR_999999]" (type names have at most seven letters).
     * Bounds the streaming hold-back.
     * Six digits are enough: a request body is capped at a few MiB and every value is several characters.
     */
    public static final int MAX_PLACEHOLDER_LENGTH = "[AADHAAR_999999]".length();

    private static final int MAX_INDEX = 999_999;
    private static final String NEUTRAL_OPEN = "[​";

    private final Set<PiiType> enabled;
    private final List<String> customTerms;
    private final NameFinder names;
    private final Map<String, String> valueToPlaceholder = new HashMap<>();
    private final Map<String, String> placeholderToValue = new LinkedHashMap<>();
    /** Values cut out of JSON text across its syntax, so they are not one string and go back as they were. */
    private final Set<String> jsonFragments = new java.util.HashSet<>();
    private final Map<PiiType, Integer> counters = new EnumMap<>(PiiType.class);

    /** A session for rule-based types only: {@code enabled} must not contain {@link PiiType#PERSON}. */
    public RedactionSession(Set<PiiType> enabled) {
        this(enabled, List.of(), NameFinder.OFF);
        if (enabled.contains(PiiType.PERSON)) {
            throw new IllegalArgumentException("PERSON needs a NameFinder");
        }
    }

    /**
     * @param customTerms the policy's deny-list, masked as {@link PiiType#CUSTOM} when that type is enabled
     * @param names       finds names when {@link PiiType#PERSON} is enabled
     */
    public RedactionSession(Set<PiiType> enabled, List<String> customTerms, NameFinder names) {
        this.enabled = enabled;
        this.customTerms = customTerms == null ? List.of() : List.copyOf(customTerms);
        this.names = names;
    }

    /**
     * Replaces every detected value in {@code text} with its placeholder.
     *
     * @throws NameDetectionUnavailableException when names are enabled and cannot be found
     */
    public String redact(String text) {
        return redact(text, false);
    }

    /**
     * {@link #redact} for JSON text, such as tool-call arguments. Values are kept unescaped, so the same
     * password in a message and in JSON is one value, and {@link #restoreJson} can escape any of them.
     */
    public String redactJson(String json) {
        return redact(json, true);
    }

    private String redact(String text, boolean json) {
        if (text == null || text.isEmpty() || enabled.isEmpty()) {
            return text;
        }
        String safe = neutralizePlaceholders(text);
        JsonText.Detectable source = json ? JsonText.detectable(safe) : new JsonText.Detectable(safe, null);
        List<PiiDetector.Match> matches = PiiDetector.detect(source.text(), enabled, customTerms, names);
        if (matches.isEmpty()) {
            return safe;
        }
        StringBuilder out = new StringBuilder(safe.length());
        int cursor = 0;
        for (PiiDetector.Match m : matches) {
            int start = source.position(m.start());
            int end = source.position(m.end());
            out.append(safe, cursor, start);
            String value = safe.substring(start, end);
            String plain = json ? JsonText.unescape(value) : value;
            String placeholder = placeholderFor(m.type(), plain != null ? plain : value);
            if (plain == null) {
                jsonFragments.add(placeholder);
            }
            out.append(placeholder);
            cursor = end;
        }
        out.append(safe, cursor, safe.length());
        return out.toString();
    }

    /** Breaks placeholder-shaped text the caller wrote, so it never restores to a real value. */
    static String neutralizePlaceholders(String text) {
        if (text.indexOf('[') < 0) {
            return text;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 8);
        int cursor = 0;
        do {
            out.append(text, cursor, m.start()).append(NEUTRAL_OPEN).append(text, m.start() + 1, m.end());
            cursor = m.end();
        } while (m.find());
        return out.append(text, cursor, text.length()).toString();
    }

    private String placeholderFor(PiiType type, String value) {
        String key = type.name() + '\u0000' + normalize(type, value);
        String existing = valueToPlaceholder.get(key);
        if (existing != null) {
            return existing;
        }
        int n = counters.getOrDefault(type, 0) + 1;
        if (n > MAX_INDEX) {
            throw new IllegalStateException("Too many distinct " + type + " values in one request");
        }
        counters.put(type, n);
        String placeholder = "[" + type.name() + "_" + n + "]";
        valueToPlaceholder.put(key, placeholder);
        placeholderToValue.put(placeholder, value);
        return placeholder;
    }

    private static String normalize(PiiType type, String value) {
        return switch (type) {
            case AADHAAR, CARD, ACCOUNT -> PiiDetector.digitsOnly(value);
            // "+91 98765 43210", "09876543210" and "9876543210" are the same number.
            case PHONE -> {
                String d = PiiDetector.digitsOnly(value);
                yield d.length() > 10 ? d.substring(d.length() - 10) : d;
            }
            // Case matters in a password or key, so two values are the same only when identical.
            case SECRET -> value;
            case EMAIL, UPI, PAN, IFSC, CUSTOM -> PiiDetector.fold(value).toLowerCase(java.util.Locale.ROOT);
            // "Flat 3,  MG Road" and "flat 3, mg road" are the same address; "Ravi  Kumar" and "ravi kumar" the same name.
            case ADDRESS, PERSON -> PiiDetector.fold(value).toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        };
    }

    /** Puts the original values back. Unknown placeholders are left unchanged. */
    public String restore(String text) {
        return restore(text, false);
    }

    /** {@link #restore} into JSON text: a quote or line break in a value is escaped, so the JSON stays valid. */
    public String restoreJson(String json) {
        return restore(json, true);
    }

    String restore(String text, boolean json) {
        if (text == null || placeholderToValue.isEmpty() || text.indexOf('[') < 0) {
            return text;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            String original = placeholderToValue.get(m.group());
            if (original == null) {
                original = m.group();
            } else if (json && !jsonFragments.contains(m.group())) {
                original = JsonText.escape(original);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(original));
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
        return new StreamingRestorer(this, false);
    }

    /** A streaming restorer for JSON text, such as streamed tool-call arguments. */
    public StreamingRestorer jsonStreamingRestorer() {
        return new StreamingRestorer(this, true);
    }
}
