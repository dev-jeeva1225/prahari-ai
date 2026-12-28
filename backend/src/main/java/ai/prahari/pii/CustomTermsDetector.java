package ai.prahari.pii;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Masks the terms a policy lists in its deny-list, such as a client or project name. Matching
 * ignores case and runs on folded text, and a term matches only as whole words: "Orion" does not
 * match inside "Orionis". Longer terms win, so "Project Orion" is one match, not "Orion".
 */
final class CustomTermsDetector implements Detector {

    /**
     * Compiled patterns per term list; policies change rarely, requests are many. Emptied when full.
     * A plain JDK map, so rule-based masking needs no library and {@link MaskCli} runs on Java alone.
     */
    private static final ConcurrentMap<List<String>, Pattern> PATTERNS = new ConcurrentHashMap<>();
    private static final int MAX_PATTERNS = 256;

    private final Pattern pattern;

    private CustomTermsDetector(Pattern pattern) {
        this.pattern = pattern;
    }

    /** A detector for {@code terms}, or null when there is nothing to match. */
    static CustomTermsDetector of(List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return null;
        }
        List<String> cleaned = terms.stream()
                .filter(t -> t != null && !t.isBlank())
                .map(t -> PiiDetector.fold(t.strip()).toLowerCase(Locale.ROOT))
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .toList();
        if (cleaned.isEmpty()) {
            return null;
        }
        if (PATTERNS.size() >= MAX_PATTERNS) {
            PATTERNS.clear();
        }
        return new CustomTermsDetector(PATTERNS.computeIfAbsent(cleaned, CustomTermsDetector::compile));
    }

    private static Pattern compile(List<String> terms) {
        String alternatives = terms.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    @Override
    public PiiType type() {
        return PiiType.CUSTOM;
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        Matcher m = pattern.matcher(folded);
        while (m.find()) {
            out.add(new PiiDetector.Match(PiiType.CUSTOM, m.start(), m.end(), original.substring(m.start(), m.end())));
        }
    }
}
