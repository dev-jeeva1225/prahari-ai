package ai.prahari.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Finds personal data in free text: Indian identifiers (Aadhaar, PAN, UPI, IFSC, bank accounts),
 * cards, phones, emails, postal addresses and a policy's own deny-listed terms.
 *
 * <p>Each type is one or more {@link Detector}s in {@link #BUILT_IN}. Most are a regular expression
 * for the shape plus, where one exists, a checksum or structural rule that rejects look-alikes;
 * addresses use {@link AddressDetector} and deny-lists {@link CustomTermsDetector}. To add a type,
 * add a {@link PiiType}, a detector and its registry entry; overlap resolution, redaction and
 * restore need no change.
 *
 * <p>Matching runs on a folded copy of the text with the same length: Unicode decimal digits
 * (Devanagari, fullwidth, ...) become ASCII digits, non-breaking and other fixed-width spaces
 * become plain spaces, Unicode dashes become '-', and fullwidth letters and symbols become ASCII.
 * Positions therefore map one to one onto the original text, and values are reported as written.
 */
public final class PiiDetector {

    public record Match(PiiType type, int start, int end, String value) {
        int length() {
            return end - start;
        }
    }

    /** PAN 4th character: the holder type (P person, C company, H HUF, F firm, ...). */
    private static final Set<Character> PAN_HOLDER_TYPES = Set.of('A', 'B', 'C', 'F', 'G', 'H', 'L', 'J', 'P', 'T');

    /** Built-in detectors. {@link PiiType#CUSTOM} is added per call from the policy's terms. */
    private static final List<Detector> BUILT_IN = List.of(
            new RegexDetector(PiiType.EMAIL,
                    Pattern.compile("(?<![\\w.+-])[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]{1,63}(?:\\.[A-Za-z0-9-]{1,63})*\\.[A-Za-z]{2,24}\\b"),
                    v -> true),
            // A bank account number is only a run of digits, so it needs a label right before it:
            // "a/c no. 1234...", "account number is ...", "acct #: ...", "khata number ...".
            // Indian account numbers have 9 to 18 digits.
            new RegexDetector(PiiType.ACCOUNT,
                    Pattern.compile("(?i)(?<![A-Za-z])(?:a/c|a\\.c\\.|acct|acc|account|khata)(?![A-Za-z])"
                            + "(?:\\s*(?:no|num|number|#)\\.?)?(?:\\s*(?:is|:|-|#|=))?[\\s:.#-]{0,4}"
                            + "(\\d(?:[ -]?\\d){8,17})(?![ -]?\\d)"),
                    v -> {
                        String d = digitsOnly(v);
                        return d.length() >= 9 && d.length() <= 18 && !d.chars().allMatch(c -> c == d.charAt(0));
                    }, 1),
            new RegexDetector(PiiType.AADHAAR,
                    Pattern.compile("(?<!\\d[ -]?)[2-9]\\d{3}[ -]?\\d{4}[ -]?\\d{4}(?![ -]?\\d)"),
                    v -> Checksums.verhoeffValid(digitsOnly(v))),
            // A 12-digit number (or a 16-digit Aadhaar Virtual ID) that the text itself calls an
            // Aadhaar is masked even when its check digit is wrong: a mistyped or made-up number is
            // still meant as one, and the label makes a false match unlikely.
            new RegexDetector(PiiType.AADHAAR,
                    Pattern.compile("(?i)(?<![A-Za-z])(?:a{1,2}dh{1,2}a{1,2}r|uidai)(?![A-Za-z])[^\\d\\n]{0,25}?"
                            + "(?<![\\d])(\\d{4}[ -]?\\d{4}[ -]?\\d{4}(?:[ -]?\\d{4})?)(?![ -]?\\d)"),
                    v -> true, 1),
            // A GSTIN embeds the holder's PAN (characters 3 to 12), so it is masked as PAN data.
            new RegexDetector(PiiType.PAN,
                    Pattern.compile("(?<![A-Za-z0-9])\\d{2}[A-Za-z]{5}\\d{4}[A-Za-z][1-9A-Za-z][Zz][0-9A-Za-z](?![A-Za-z0-9])"),
                    v -> PAN_HOLDER_TYPES.contains(Character.toUpperCase(v.charAt(5))) && Checksums.gstinValid(v)),
            // Letters may not touch the PAN, digits may: a PAN inside an invalid GSTIN is still found.
            new RegexDetector(PiiType.PAN,
                    Pattern.compile("(?<![A-Za-z])[A-Za-z]{5}\\d{4}[A-Za-z](?![A-Za-z])"),
                    v -> PAN_HOLDER_TYPES.contains(Character.toUpperCase(v.charAt(3)))),
            new RegexDetector(PiiType.CARD,
                    Pattern.compile("(?<![\\d])\\d(?:[ -]?\\d){12,18}(?![\\d])"),
                    v -> {
                        String d = digitsOnly(v);
                        return d.length() >= 13 && d.length() <= 19 && Checksums.luhnValid(d);
                    }),
            new RegexDetector(PiiType.UPI,
                    Pattern.compile("(?<![\\w.@-])[A-Za-z0-9][A-Za-z0-9._-]{1,255}@[A-Za-z]{2,64}(?![\\w@]|\\.[A-Za-z])"),
                    v -> true),
            new RegexDetector(PiiType.IFSC,
                    Pattern.compile("\\b[A-Z]{4}0[A-Z0-9]{6}\\b"),
                    v -> true),
            new RegexDetector(PiiType.PHONE,
                    Pattern.compile("(?<![\\d+])(?:\\+?91[ -]?|0)?[6-9]\\d{4}[ -]?\\d{5}(?![\\d])"),
                    v -> true),
            new AddressDetector());

    private PiiDetector() {
    }

    /** Same as {@link #detect(String, Set, List)} without deny-listed terms. */
    public static List<Match> detect(String text, Set<PiiType> enabled) {
        return detect(text, enabled, List.of());
    }

    /**
     * Returns non-overlapping matches ordered by position. When matches overlap the longest
     * wins; on equal length the type declared first in {@link PiiType} wins. Runs in
     * O(n log n) in the number of candidates, so dense input cannot make it quadratic.
     * {@code customTerms} are matched only when {@link PiiType#CUSTOM} is enabled.
     */
    public static List<Match> detect(String text, Set<PiiType> enabled, List<String> customTerms) {
        if (text == null || text.isEmpty() || enabled.isEmpty()) {
            return List.of();
        }
        String folded = fold(text);
        List<Match> candidates = new ArrayList<>();
        for (Detector detector : BUILT_IN) {
            if (enabled.contains(detector.type())) {
                detector.find(folded, text, candidates);
            }
        }
        if (enabled.contains(PiiType.CUSTOM)) {
            CustomTermsDetector custom = CustomTermsDetector.of(customTerms);
            if (custom != null) {
                custom.find(folded, text, candidates);
            }
        }
        candidates.sort((a, b) -> {
            if (a.length() != b.length()) {
                return Integer.compare(b.length(), a.length());
            }
            if (a.type() != b.type()) {
                return Integer.compare(a.type().ordinal(), b.type().ordinal());
            }
            return Integer.compare(a.start(), b.start());
        });
        // Accepted spans never overlap, so the nearest span starting at or before c.start and the
        // nearest one starting after it are the only ones that can overlap c.
        TreeMap<Integer, Match> accepted = new TreeMap<>();
        for (Match c : candidates) {
            Map.Entry<Integer, Match> before = accepted.floorEntry(c.start());
            if (before != null && before.getValue().end() > c.start()) {
                continue;
            }
            Map.Entry<Integer, Match> after = accepted.higherEntry(c.start());
            if (after != null && after.getKey() < c.end()) {
                continue;
            }
            accepted.put(c.start(), c);
        }
        return List.copyOf(accepted.values());
    }

    /** ASCII digits of {@code s}, after folding Unicode digits. */
    static String digitsOnly(String s) {
        String f = fold(s);
        StringBuilder sb = new StringBuilder(f.length());
        for (int i = 0; i < f.length(); i++) {
            char ch = f.charAt(i);
            if (ch >= '0' && ch <= '9') {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * Same-length folding used for matching: every char maps to exactly one char, so match
     * positions in the folded text are valid in the original.
     */
    static String fold(String s) {
        char[] out = null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            char f = foldChar(ch);
            if (f != ch) {
                if (out == null) {
                    out = s.toCharArray();
                }
                out[i] = f;
            }
        }
        return out == null ? s : new String(out);
    }

    private static char foldChar(char ch) {
        if (ch < 0x80) {
            return ch;
        }
        if (Character.isDigit(ch)) {
            int d = Character.digit(ch, 10);
            if (d >= 0) {
                return (char) ('0' + d);
            }
        }
        switch (ch) {
            case ' ', ' ', ' ', ' ', ' ', ' ', ' ', '　':
                return ' ';
            case '‐', '‑', '‒', '–', '—', '―', '−', '﹣', '－':
                return '-';
            default:
                break;
        }
        // Fullwidth ASCII block (letters, '@', '.', '+', '_', ...).
        if (ch >= '！' && ch <= '～') {
            return (char) (ch - 0xFEE0);
        }
        return ch;
    }
}
