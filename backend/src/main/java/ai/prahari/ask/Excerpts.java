package ai.prahari.ask;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** A short plain-text window of a chunk, starting near the first word of the question it contains. */
final class Excerpts {

    static final int LENGTH = 280;
    private static final int LEAD = 60;
    /** Prefix length used to match words: "cached" finds "cache", "limits" finds "limit". */
    private static final int STEM = 5;
    private static final Set<String> STOP = Set.of("what", "which", "where", "when", "does", "about", "with",
            "there", "their", "this", "that", "have", "from", "into", "should", "would", "could", "prahari");

    private Excerpts() {
    }

    static String of(String markdown, String question) {
        String text = Markdown.plain(markdown);
        if (text.length() <= LENGTH) {
            return text;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> words = Arrays.stream(question.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}_-]+"))
                .filter(w -> w.length() >= 4 && !STOP.contains(w))
                .map(w -> w.substring(0, Math.min(STEM, w.length())))
                .collect(Collectors.toSet());
        int hit = words.stream().mapToInt(w -> wordStart(lower, w)).filter(i -> i >= 0).min().orElse(0);
        int start = hit <= LEAD ? 0 : text.lastIndexOf(' ', hit - LEAD) + 1;
        int end = Math.min(text.length(), start + LENGTH);
        if (end < text.length()) {
            int space = text.lastIndexOf(' ', end);
            end = space > start ? space : end;
        }
        return (start > 0 ? "…" : "") + text.substring(start, end).strip() + (end < text.length() ? "…" : "");
    }

    /** First occurrence of {@code prefix} at the start of a word. */
    private static int wordStart(String text, String prefix) {
        for (int i = text.indexOf(prefix); i >= 0; i = text.indexOf(prefix, i + 1)) {
            if (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1))) {
                return i;
            }
        }
        return -1;
    }
}
