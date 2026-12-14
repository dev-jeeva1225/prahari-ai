package ai.prahari.pii;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The plain-Java steps around the name model: preparing its input and turning its word labels
 * into name spans. Kept apart from {@link OnnxNameModel} so they are unit-tested without a model.
 *
 * <p>The clean-up rules were tuned on {@code evals/pii/names/dev.jsonl} only, then frozen before
 * the held-out set was run; see ADR-0015. Change them only against the dev set.
 */
final class NameSpans {

    /** One word as the model labelled it, in UTF-16 positions of the original text. */
    record Word(int start, int end, boolean person) {
    }

    /** Greetings and honorifics the model often includes in a name: "Shri Ram Prasad" masks "Ram Prasad". */
    private static final Pattern HONORIFIC = Pattern.compile(
            "(?i)(?:(?:shri|shrimati|smt|sri|mr|mrs|ms|miss|dr|prof|hi|hello|dear|thanks|myself)\\.?\\s+)+");
    /** Hinglish particles after a name: "Mera naam Rahul hai" masks "Rahul". */
    private static final Pattern FILLER = Pattern.compile("(?i)(?:\\s+(?:hai|ji|ka|ki|ke|ko|ne|se))+$");
    /** Words the model tags as names on their own but that are never one. */
    private static final Set<String> NOT_NAMES = Set.of(
            "mera", "meri", "mere", "hi", "hello", "dear", "shri", "smt", "sir", "madam", "ji");
    private static final String TRIM = " ,:;!?()\"";
    /**
     * Only spaces, tabs and dots between two name words: "Ravi Kumar", "S. P. Balasubramaniam".
     * Not line breaks: two names on two lines are two people.
     */
    private static final Pattern JOINABLE_GAP = Pattern.compile("[ \\t\\u00A0.]*");

    private NameSpans() {
    }

    /**
     * All-lowercase chat gives a cased model nothing to go on, so the model sees each word
     * capitalised. Text with any capital letter is passed as written. The result has the same
     * length as {@code text}: each changed char maps to exactly one char.
     */
    static String truecase(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isUpperCase(text.charAt(i))) {
                return text;
            }
        }
        char[] out = text.toCharArray();
        for (int i = 0; i < out.length; i++) {
            boolean wordStart = i == 0 || !Character.isLetterOrDigit(out[i - 1]);
            if (wordStart && Character.isLowerCase(out[i])) {
                out[i] = Character.toTitleCase(out[i]);
            }
        }
        return new String(out);
    }

    /**
     * Splits {@code [from, to)} of {@code text} into consecutive pieces of at most {@code maxChars},
     * cutting after whitespace where possible so that a word is never split, and never inside a
     * surrogate pair. Returns {@code [start, end)} pairs that cover the range exactly.
     */
    static List<int[]> chunks(String text, int from, int to, int maxChars) {
        if (maxChars < 2) {
            throw new IllegalArgumentException("maxChars must be at least 2");
        }
        List<int[]> out = new ArrayList<>();
        int start = from;
        while (start < to) {
            int end = Math.min(to, start + maxChars);
            if (end < to) {
                int cut = end;
                while (cut > start + maxChars / 2 && !Character.isWhitespace(text.charAt(cut - 1))) {
                    cut--;
                }
                end = Character.isWhitespace(text.charAt(cut - 1)) ? cut : end;
                if (Character.isHighSurrogate(text.charAt(end - 1))) {
                    end--;
                }
            }
            out.add(new int[] {start, end});
            start = end;
        }
        return out;
    }

    /**
     * Joins neighbouring name words into names, then trims what the model tends to include
     * around a name: honorifics and greetings before it, Hinglish particles, punctuation, a
     * possessive "'s" and a full stop after it. Drops what is left if it is shorter than two
     * letters or a known non-name.
     */
    static List<NameFinder.Span> spans(String text, List<Word> words) {
        List<Word> sorted = new ArrayList<>(words);
        sorted.sort(Comparator.comparingInt(Word::start));
        List<int[]> joined = new ArrayList<>();
        for (Word w : sorted) {
            if (!w.person()) {
                continue;
            }
            int[] last = joined.isEmpty() ? null : joined.getLast();
            if (last != null && w.start() >= last[1]
                    && JOINABLE_GAP.matcher(text).region(last[1], w.start()).matches()) {
                last[1] = w.end();
            } else if (last == null || w.start() >= last[1]) {
                joined.add(new int[] {w.start(), w.end()});
            }
        }
        List<NameFinder.Span> out = new ArrayList<>();
        for (int[] j : joined) {
            NameFinder.Span s = clean(text, j[0], j[1]);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static NameFinder.Span clean(String text, int start, int end) {
        int a = start;
        int b = end;
        Matcher honorific = HONORIFIC.matcher(text).region(a, b);
        if (honorific.lookingAt()) {
            a = honorific.end();
        }
        Matcher filler = FILLER.matcher(text).region(a, b);
        if (filler.find()) {
            b = filler.start();
        }
        while (a < b && TRIM.indexOf(text.charAt(a)) >= 0) {
            a++;
        }
        while (b > a && TRIM.indexOf(text.charAt(b - 1)) >= 0) {
            b--;
        }
        if (b - a > 2 && (text.charAt(b - 2) == '\'' || text.charAt(b - 2) == '’')
                && Character.toLowerCase(text.charAt(b - 1)) == 's') {
            b -= 2;
        }
        while (b > a && text.charAt(b - 1) == '.' && !endsWithInitial(text, a, b - 1)) {
            b--;
        }
        if (letters(text, a, b) < 2 || NOT_NAMES.contains(text.substring(a, b).toLowerCase(Locale.ROOT))) {
            return null;
        }
        return new NameFinder.Span(a, b);
    }

    /** True when the letters right before {@code dot} are a single letter: the "K" in "Srinivasan K.". */
    private static boolean endsWithInitial(String text, int from, int dot) {
        int i = dot;
        while (i > from && Character.isLetter(text.charAt(i - 1))) {
            i--;
        }
        return dot - i == 1;
    }

    private static int letters(String text, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) {
            if (Character.isLetter(text.charAt(i))) {
                n++;
            }
        }
        return n;
    }
}
