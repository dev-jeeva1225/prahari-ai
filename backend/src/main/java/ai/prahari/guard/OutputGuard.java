package ai.prahari.guard;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import ai.prahari.pii.PiiDetector;

/**
 * Finds a policy's banned phrases in model output. Matching ignores case, runs on folded text
 * (fullwidth letters, odd spaces and dashes count as plain ones), needs whole words ("risk-free"
 * does not match inside "risk-freely"), and lets the words of a phrase be separated by up to four
 * whitespace characters, so a line break or double space does not slip a phrase through. Longer
 * phrases win when two overlap. A word followed by {@code _<digit>} is never a match, so a phrase
 * such as "phone" cannot break a PII placeholder like {@code [PHONE_1]} before it is restored.
 */
public final class OutputGuard {

    /** Whitespace allowed between the words of a phrase. Bounded, so a match has a known maximum length. */
    private static final int MAX_GAP = 4;

    /** Characters after a match that decide whether it counts: {@code _} and a digit (placeholder). */
    static final int LOOKAHEAD = 2;

    /** Compiled guards per phrase list; policies change rarely, replies are many. */
    private static final Cache<List<String>, OutputGuard> GUARDS = Caffeine.newBuilder().maximumSize(256).build();

    private final Pattern pattern;
    private final int maxMatchLength;

    private OutputGuard(Pattern pattern, int maxMatchLength) {
        this.pattern = pattern;
        this.maxMatchLength = maxMatchLength;
    }

    /** The guard for {@code terms}, or null when there is nothing to look for. */
    public static OutputGuard of(List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return null;
        }
        List<String> cleaned = terms.stream()
                .filter(t -> t != null && !t.isBlank())
                .map(t -> String.join(" ", PiiDetector.fold(t.strip()).toLowerCase(Locale.ROOT).split("\\s+")))
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .toList();
        return cleaned.isEmpty() ? null : GUARDS.get(cleaned, OutputGuard::compile);
    }

    private static OutputGuard compile(List<String> terms) {
        int max = 0;
        StringBuilder alternatives = new StringBuilder();
        for (String term : terms) {
            String[] words = term.split(" ");
            max = Math.max(max, term.length() + (MAX_GAP - 1) * (words.length - 1));
            if (!alternatives.isEmpty()) {
                alternatives.append('|');
            }
            alternatives.append(java.util.Arrays.stream(words).map(Pattern::quote)
                    .collect(Collectors.joining("\\s{1," + MAX_GAP + "}")));
        }
        Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])(?!_\\d)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return new OutputGuard(p, max);
    }

    /** The longest text one match can span; a stream holds back this many characters. */
    int maxMatchLength() {
        return maxMatchLength;
    }

    /** A matcher over the folded form of {@code text}; its positions are valid in {@code text}. */
    Matcher matcher(String text) {
        return pattern.matcher(PiiDetector.fold(text));
    }

    /** The result of checking a complete reply. */
    public record Result(String text, int hits, boolean replaced) {
    }

    /** Applies {@code rules} to a complete reply. */
    public static Result apply(OutputRules rules, String text) {
        OutputGuard guard = rules == null ? null : of(rules.bannedTerms());
        if (guard == null || text == null || text.isEmpty()) {
            return new Result(text, 0, false);
        }
        Matcher m = guard.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        int hits = 0;
        while (m.find()) {
            hits++;
            out.append(text, cursor, m.start()).append(OutputRules.MASK);
            cursor = m.end();
        }
        if (hits == 0) {
            return new Result(text, 0, false);
        }
        if (rules.action() == OutputRules.Action.REPLACE) {
            return new Result(rules.replacementText(), hits, true);
        }
        return new Result(out.append(text, cursor, text.length()).toString(), hits, false);
    }

    /** A guard for a streamed reply, or null when the rules have no phrases. */
    public static StreamingOutputGuard streaming(OutputRules rules) {
        OutputGuard guard = rules == null ? null : of(rules.bannedTerms());
        return guard == null ? null : new StreamingOutputGuard(guard, rules.action());
    }
}
