package ai.prahari.cache;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    /**
     * Words with a clear opposite ("enable"/"disable", "above"/"below", "buy"/"sell"). Embeddings put
     * such pairs very close together, so each occurrence becomes part of the fingerprint and two
     * prompts that differ only in direction never share a cached answer. Very common words with
     * opposites ("in", "up", "first") are left out because they would block too many paraphrases.
     */
    private static final Set<String> POLAR = Set.of(
            "above", "accept", "activate", "after", "allow", "approve", "before", "below", "block", "borrow",
            "buy", "cancel", "charge", "cheaper", "close", "complete", "confirm", "costlier", "credit", "deactivate",
            "debit", "decline", "decrease", "deny", "deposit", "disable", "downgrade", "download", "earliest", "enable",
            "exclude", "export", "failed", "failure", "fall", "faster", "gain", "grant", "higher", "highest",
            "import", "inbound", "include", "incoming", "incomplete", "increase", "invalid", "larger", "latest", "lend",
            "lock", "loss", "lower", "lowest", "max", "maximum", "min", "minimum", "open", "outbound",
            "outgoing", "profit", "receive", "refund", "reject", "remove", "revoke", "rise", "sell", "send",
            "slower", "smaller", "subscribe", "success", "successful", "unblock", "unlock", "unsubscribe", "upgrade", "upload",
            "valid", "withdraw");
    private static final Map<String, String> POLAR_FORMS = Map.ofEntries(
            Map.entry("enabled", "enable"), Map.entry("disabled", "disable"), Map.entry("enabling", "enable"), Map.entry("disabling", "disable"),
            Map.entry("bought", "buy"), Map.entry("buying", "buy"), Map.entry("selling", "sell"), Map.entry("sold", "sell"),
            Map.entry("including", "include"), Map.entry("excluding", "exclude"), Map.entry("included", "include"), Map.entry("excluded", "exclude"),
            Map.entry("increased", "increase"), Map.entry("decreased", "decrease"), Map.entry("increasing", "increase"), Map.entry("decreasing", "decrease"),
            Map.entry("completed", "complete"), Map.entry("opened", "open"), Map.entry("closed", "close"), Map.entry("locked", "lock"),
            Map.entry("unlocked", "unlock"), Map.entry("blocked", "block"), Map.entry("unblocked", "unblock"), Map.entry("credited", "credit"),
            Map.entry("debited", "debit"), Map.entry("upgraded", "upgrade"), Map.entry("downgraded", "downgrade"), Map.entry("removed", "remove"),
            Map.entry("deposited", "deposit"), Map.entry("withdrawn", "withdraw"), Map.entry("withdrew", "withdraw"), Map.entry("withdrawal", "withdraw"),
            Map.entry("accepted", "accept"), Map.entry("rejected", "reject"), Map.entry("approved", "approve"), Map.entry("declined", "decline"),
            Map.entry("subscribed", "subscribe"), Map.entry("unsubscribed", "unsubscribe"), Map.entry("sent", "send"), Map.entry("received", "receive"),
            Map.entry("activated", "activate"), Map.entry("deactivated", "deactivate"), Map.entry("allowed", "allow"), Map.entry("denied", "deny"),
            Map.entry("cancelled", "cancel"), Map.entry("canceled", "cancel"), Map.entry("confirmed", "confirm"), Map.entry("revoked", "revoke"),
            Map.entry("granted", "grant"), Map.entry("minimum", "minimum"), Map.entry("maximum", "maximum"), Map.entry("refunded", "refund"),
            Map.entry("charged", "charge"));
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
            } else if (POLAR.contains(lower) || POLAR_FORMS.containsKey(lower)) {
                parts.add("pol:" + POLAR_FORMS.getOrDefault(lower, lower));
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
