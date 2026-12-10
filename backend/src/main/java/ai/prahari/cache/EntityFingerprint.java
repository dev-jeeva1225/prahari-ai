package ai.prahari.cache;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "entity guard" for the semantic cache.
 *
 * <p>Embeddings place "Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" almost on top of
 * each other, so a plain semantic cache would return the wrong answer. Before serving a
 * semantic hit, Prahari compares a fingerprint of the details that change meaning: numbers,
 * identifiers, PII placeholders, emails and URLs, month and day words, negations, and likely
 * proper nouns. A hit is only served when the fingerprints are equal.
 */
public final class EntityFingerprint {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\[[A-Z]+_\\d+]");
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[,.]\\d+)*");
    private static final Pattern WORD = Pattern.compile("[\\p{L}][\\p{L}\\p{N}'’_-]*|[\\p{N}]+[\\p{L}][\\p{L}\\p{N}_-]*");

    private static final Pattern TOKENS = Pattern.compile(WORD.pattern() + "|" + NUMBER.pattern() + "|[.!?\\n]");

    private static final Set<String> NEGATIONS = Set.of(
            "not", "no", "never", "none", "nothing", "without", "cannot", "neither", "nor");
    private static final Set<String> TIME_WORDS = Set.of(
            "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june",
            "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov", "november",
            "dec", "december", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
            "today", "tomorrow", "yesterday", "tonight", "weekly", "monthly", "yearly", "daily");
    /** Capitalized words that are common in requests and are not names. */
    private static final Set<String> NOT_NAMES = Set.of(
            "i", "i'm", "i've", "i'll", "please", "thanks", "thank", "hi", "hello", "hey", "ok", "okay",
            "the", "a", "an", "my", "your", "our", "what", "how", "why", "when", "where", "which", "who",
            "can", "could", "would", "should", "is", "are", "do", "does", "did", "will", "explain", "tell", "give");

    private EntityFingerprint() {
    }

    /** Returns a canonical, order-independent fingerprint string. */
    public static String of(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        String rest = text;
        rest = extract(PLACEHOLDER, rest, parts, "ph:", false);
        rest = extract(URL, rest, parts, "url:", true);
        rest = extract(EMAIL, rest, parts, "email:", true);

        boolean sentenceStart = true;
        Matcher words = TOKENS.matcher(rest);
        while (words.find()) {
            String token = words.group();
            if (token.matches("[.!?\\n]")) {
                sentenceStart = true;
                continue;
            }
            if (Character.isDigit(token.charAt(0)) && NUMBER.matcher(token).matches()) {
                parts.add("num:" + normalizeNumber(token));
                sentenceStart = false;
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT).replace('’', '\'');
            if (lower.chars().anyMatch(Character::isDigit)) {
                parts.add("id:" + lower); // order IDs, plan codes, versions like "v2"
            } else if (NEGATIONS.contains(lower) || lower.endsWith("n't")) {
                parts.add("neg");
            } else if (TIME_WORDS.contains(lower)) {
                parts.add("time:" + lower);
            } else if (!sentenceStart && Character.isUpperCase(token.charAt(0)) && !NOT_NAMES.contains(lower)) {
                parts.add("name:" + lower);
            }
            sentenceStart = false;
        }
        parts.sort(String::compareTo);
        return String.join("|", parts);
    }

    private static String extract(Pattern p, String text, List<String> parts, String tag, boolean lowercase) {
        Matcher m = p.matcher(text);
        StringBuilder rest = new StringBuilder();
        while (m.find()) {
            String v = m.group();
            parts.add(tag + (lowercase ? v.toLowerCase(Locale.ROOT) : v));
            m.appendReplacement(rest, " ");
        }
        m.appendTail(rest);
        return rest.toString();
    }

    /** "5,000" and "5000" are the same amount; "5.0" and "5" are kept distinct on purpose. */
    private static String normalizeNumber(String n) {
        return n.replaceAll(",(?=\\d{2,3}\\b)", "").replace(",", "");
    }
}
