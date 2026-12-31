package ai.prahari.cache;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ai.prahari.pii.PiiDetector;

/**
 * The "entity guard" for the semantic cache.
 *
 * <p>Embeddings place "Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" almost on top of
 * each other, so a plain semantic cache would return the wrong answer. Before serving a
 * semantic hit, Prahari compares a fingerprint of the details that change meaning: numbers,
 * identifiers, PII placeholders, emails and URLs, month and day words, negations, and likely
 * proper nouns, currencies and scale or unit words ("lakh", "crore", "%", "5 days"), in the order
 * they appear. A hit is only served when the fingerprints are equal; {@link ContentGuard} then
 * checks the words around them.
 */
public final class EntityFingerprint {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\[[A-Z]+_\\d+]");
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[,.]\\d+)*");
    private static final Pattern WORD = Pattern.compile("[\\p{L}][\\p{L}\\p{N}'’_-]*|[\\p{N}]+[\\p{L}][\\p{L}\\p{N}_-]*");

    private static final Pattern TOKENS = Pattern.compile(WORD.pattern() + "|" + NUMBER.pattern() + "|[₹$€£%]|" + "(?:[<>=]=?|!=|[≤≥≠+*×÷])|(?<=[\\d)] )[-/](?= [\\d(])" + "|[.!?\\n]");

    /** Written "a.m." or "p.m.", which would otherwise end a sentence. */
    private static final Pattern DOTTED_MERIDIEM = Pattern.compile("(?i)(?<!\\p{L})([ap])\\.m\\b\\.?");
    /** How many small words may stand between "from" and its source: "from all of my savings". */
    private static final int MAX_FROM_GAP = 3;

    private static final Set<String> OPERATORS = Set.of(
            "<", ">", "=", "<=", ">=", "==", "!=", "≤", "≥", "≠", "+", "-", "*", "/", "×", "÷");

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

    /** Currency symbols and words, bound to the amount next to them. */
    private static final Map<String, String> CURRENCIES = Map.ofEntries(
            Map.entry("₹", "inr"), Map.entry("rs", "inr"), Map.entry("inr", "inr"), Map.entry("rupee", "inr"),
            Map.entry("rupees", "inr"), Map.entry("$", "usd"), Map.entry("usd", "usd"), Map.entry("dollar", "usd"),
            Map.entry("dollars", "usd"), Map.entry("€", "eur"), Map.entry("eur", "eur"), Map.entry("euro", "eur"),
            Map.entry("euros", "eur"), Map.entry("£", "gbp"), Map.entry("gbp", "gbp"));
    /** Scale words change an amount wherever they appear ("5 lakh" vs "5 crore"). */
    private static final Map<String, String> SCALES = Map.ofEntries(
            Map.entry("hundred", "hundred"), Map.entry("hundreds", "hundred"), Map.entry("thousand", "thousand"),
            Map.entry("thousands", "thousand"), Map.entry("lakh", "lakh"), Map.entry("lakhs", "lakh"),
            Map.entry("lac", "lakh"), Map.entry("lacs", "lakh"), Map.entry("crore", "crore"), Map.entry("crores", "crore"),
            Map.entry("cr", "crore"), Map.entry("million", "million"), Map.entry("millions", "million"),
            Map.entry("mn", "million"), Map.entry("billion", "billion"), Map.entry("billions", "billion"),
            Map.entry("bn", "billion"), Map.entry("percent", "pct"), Map.entry("%", "pct"));
    /** Units only count right after a number ("5 days"), so "how many days" alone stays neutral. */
    private static final Map<String, String> UNITS = Map.ofEntries(
            Map.entry("second", "second"), Map.entry("seconds", "second"), Map.entry("sec", "second"), Map.entry("secs", "second"),
            Map.entry("minute", "minute"), Map.entry("minutes", "minute"), Map.entry("min", "minute"), Map.entry("mins", "minute"),
            Map.entry("hour", "hour"), Map.entry("hours", "hour"), Map.entry("hr", "hour"), Map.entry("hrs", "hour"),
            Map.entry("day", "day"), Map.entry("days", "day"), Map.entry("week", "week"), Map.entry("weeks", "week"),
            Map.entry("month", "month"), Map.entry("months", "month"), Map.entry("year", "year"), Map.entry("years", "year"),
            Map.entry("yr", "year"), Map.entry("yrs", "year"), Map.entry("kg", "kg"), Map.entry("kgs", "kg"),
            Map.entry("g", "g"), Map.entry("gm", "g"), Map.entry("gram", "g"), Map.entry("grams", "g"),
            Map.entry("km", "km"), Map.entry("kms", "km"), Map.entry("m", "m"), Map.entry("meter", "m"),
            Map.entry("meters", "m"), Map.entry("metre", "m"), Map.entry("metres", "m"), Map.entry("cm", "cm"),
            Map.entry("mm", "mm"), Map.entry("l", "l"), Map.entry("litre", "l"), Map.entry("litres", "l"),
            Map.entry("liter", "l"), Map.entry("liters", "l"), Map.entry("ml", "ml"), Map.entry("kb", "kb"),
            Map.entry("mb", "mb"), Map.entry("gb", "gb"), Map.entry("tb", "tb"), Map.entry("am", "am"), Map.entry("pm", "pm"));

    private EntityFingerprint() {
    }

    private record Part(int position, String token) {
    }

    /**
     * Returns a canonical fingerprint string. Entities keep the order in which they appear, because
     * order carries meaning: "from Ravi to Amit" is not "from Amit to Ravi", and 03/04 is not 04/03.
     */
    public static String of(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        List<Part> parts = new ArrayList<>();
        // Devanagari or fullwidth digits are the same numbers: "₹५००" is ₹500.
        String rest = DOTTED_MERIDIEM.matcher(PiiDetector.fold(text)).replaceAll("$1m ");
        rest = extract(PLACEHOLDER, rest, parts, "ph:", false);
        rest = extract(URL, rest, parts, "url:", true);
        rest = extract(EMAIL, rest, parts, "email:", true);

        boolean sentenceStart = true;
        boolean afterNumber = false;
        String operator = null; // counts only right before a number: "x > 5"
        int fromGap = 0; // words left in which "from" still waits for what it refers to
        Matcher words = TOKENS.matcher(rest);
        while (words.find()) {
            String token = words.group();
            int at = words.start();
            if (token.matches("[.!?\\n]")) {
                sentenceStart = true;
                afterNumber = false;
                operator = token.equals(".") ? operator : null; // "> Rs. 500"
                fromGap = 0;
                continue;
            }
            if (OPERATORS.contains(token)) {
                operator = token;
                afterNumber = false;
                continue;
            }
            String operatorBefore = operator;
            operator = CURRENCIES.containsKey(token.toLowerCase(Locale.ROOT)) ? operator : null; // "> ₹500", "> Rs 500"
            if (Character.isDigit(token.charAt(0)) && NUMBER.matcher(token).matches()) {
                if (operatorBefore != null) {
                    parts.add(new Part(at, "op:" + operatorBefore));
                }
                parts.add(new Part(at, "num:" + normalizeNumber(token)));
                fromGap = 0;
                sentenceStart = false;
                afterNumber = true;
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT).replace('’', '\'');
            // "from savings to current" is not "from current to savings". Only "from" is recorded: "to"
            // mostly starts a verb ("how to reset"), and a changed "from" already tells the two apart.
            if (lower.equals("from")) {
                fromGap = MAX_FROM_GAP;
            } else if (fromGap > 0) {
                String source = ContentGuard.stem(token);
                if (ContentGuard.isContent(source)) {
                    parts.add(new Part(at, "from:" + source));
                    fromGap = 0;
                } else {
                    fromGap--;
                }
            }
            boolean wasAfterNumber = afterNumber;
            afterNumber = false;
            if (CURRENCIES.containsKey(lower)) {
                parts.add(new Part(at, "cur:" + CURRENCIES.get(lower)));
            } else if (SCALES.containsKey(lower)) {
                parts.add(new Part(at, "unit:" + SCALES.get(lower)));
                afterNumber = wasAfterNumber; // "5 lakh rupees"
            } else if (wasAfterNumber && UNITS.containsKey(lower)) {
                parts.add(new Part(at, "unit:" + UNITS.get(lower)));
            } else if (lower.chars().anyMatch(Character::isDigit)) {
                parts.add(new Part(at, "id:" + lower)); // order IDs, plan codes, versions like "v2", "5k"
            } else if (NEGATIONS.contains(lower) || lower.endsWith("n't")) {
                parts.add(new Part(at, "neg"));
            } else if (POLAR.contains(lower) || POLAR_FORMS.containsKey(lower)) {
                parts.add(new Part(at, "pol:" + POLAR_FORMS.getOrDefault(lower, lower)));
            } else if (TIME_WORDS.contains(lower)) {
                parts.add(new Part(at, "time:" + lower));
            } else if (token.length() >= 2 && token.equals(token.toUpperCase(Locale.ROOT)) && !NOT_NAMES.contains(lower)) {
                parts.add(new Part(at, "acr:" + lower)); // UPI, KYC, SBI: their own kind, ordered apart from names
            } else if (!sentenceStart && Character.isUpperCase(token.charAt(0)) && !NOT_NAMES.contains(lower)) {
                parts.add(new Part(at, "name:" + lower));
            }
            sentenceStart = false;
        }
        parts.sort(Comparator.comparingInt(Part::position));
        List<String> tokens = new ArrayList<>(parts.size());
        parts.forEach(p -> tokens.add(p.token()));
        bindCurrencies(tokens);
        List<String> bound = bindToAmounts(tokens);
        // Order matters within one kind of entity (two names, two numbers), not across kinds:
        // "remind me on Saturday to pay Meera" and "pay Meera on Saturday" carry the same details.
        bound.sort(Comparator.comparing(EntityFingerprint::kind)); // stable: keeps order within a kind
        return String.join("|", bound);
    }

    private static String kind(String token) {
        int colon = token.indexOf(':');
        return colon < 0 ? token : token.substring(0, colon);
    }

    /** "₹500", "Rs 500" and "500 rupees" all become num:500 followed by cur:inr. */
    private static void bindCurrencies(List<String> tokens) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (tokens.get(i).startsWith("cur:") && tokens.get(i + 1).startsWith("num:")) {
                String cur = tokens.get(i);
                tokens.set(i, tokens.get(i + 1));
                tokens.set(i + 1, cur);
                i++;
            }
        }
    }

    /** Folds the scale, unit and currency words that follow a number into it: num:5:lakh:inr. */
    private static List<String> bindToAmounts(List<String> tokens) {
        List<String> out = new ArrayList<>(tokens.size());
        for (String t : tokens) {
            boolean qualifier = t.startsWith("unit:") || t.startsWith("cur:");
            if (qualifier && !out.isEmpty() && out.getLast().startsWith("num:")) {
                out.set(out.size() - 1, out.getLast() + ":" + t.substring(t.indexOf(':') + 1));
            } else {
                out.add(t);
            }
        }
        return out;
    }

    /** Replaces matches with spaces of the same length, so positions stay comparable. */
    private static String extract(Pattern p, String text, List<Part> parts, String tag, boolean lowercase) {
        Matcher m = p.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder rest = new StringBuilder(text);
        do {
            String v = m.group();
            parts.add(new Part(m.start(), tag + (lowercase ? v.toLowerCase(Locale.ROOT) : v)));
            for (int i = m.start(); i < m.end(); i++) {
                rest.setCharAt(i, ' ');
            }
        } while (m.find());
        return rest.toString();
    }

    /** "5,000" and "5000" are the same amount; "5.0" and "5" are kept distinct on purpose. */
    private static String normalizeNumber(String n) {
        return n.replaceAll(",(?=\\d{2,3}\\b)", "").replace(",", "");
    }
}
