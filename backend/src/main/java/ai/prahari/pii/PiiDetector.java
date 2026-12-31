package ai.prahari.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds personal data in free text: Indian identifiers (Aadhaar, PAN, UPI, IFSC, bank accounts),
 * cards, phones, emails, postal addresses, a policy's own deny-listed terms and, when a policy
 * asks for them, credentials and person names.
 *
 * <p>Each type is one or more {@link Detector}s in {@link #BUILT_IN}. Most are a regular expression
 * for the shape plus, where one exists, a checksum or structural rule that rejects look-alikes;
 * addresses use {@link AddressDetector}, deny-lists {@link CustomTermsDetector} and names a
 * {@link NameFinder} model through {@link NameDetector}. To add a type,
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

    /** A date in digits: "01-01-1990", "1/1/90", "1990-01-01". Next to an ID it is a separate value. */
    static final String DATE = "(?:\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2})(?!\\d)";

    /**
     * Built-in rule-based detectors. {@link PiiType#CUSTOM} and {@link PiiType#PERSON} are added
     * per call: one from the policy's terms, the other from the caller's {@link NameFinder}.
     */
    private static final List<Detector> BUILT_IN = List.of(
            new RegexDetector(PiiType.EMAIL,
                    Pattern.compile("(?<![\\w.+-])[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]{1,63}(?:\\.[A-Za-z0-9-]{1,63}){0,20}\\.[A-Za-z]{2,24}\\b"),
                    v -> true),
            // A bank account number is only a run of digits, so it needs a label right before it:
            // "a/c no. 1234...", "Acc. No. ...", "account number is ...", "accountNumber": "...".
            // Indian account numbers have 9 to 18 digits. When another number follows, the account
            // is the groups before a date or a mobile number, or else the digits written together.
            new RegexDetector(PiiType.ACCOUNT,
                    Pattern.compile("(?i)(?:(?<![A-Za-z])|(?-i:(?<=[a-z])(?=A)))(?:a/c|a\\.c\\.|acct|acc|account|khata)"
                            + "(?=(?:no|num|number)?(?![A-Za-z]))\\.?(?:[\\s_-]*(?:no|num|number|#)(?![A-Za-z])\\.?)?"
                            + "\\\\?[\"']?(?:\\s*(?:is|:|-|#|=))?[\\s:.#\"'\\\\-]{0,4}"
                            + "(\\d(?:[ -]?\\d){8,17}(?= (?:" + DATE + "|[6-9]\\d{4} ?\\d{5}(?!\\d)))"
                            + "|\\d(?:[ -]?\\d){8,17}(?![ -]?\\d)|\\d{9,18}(?!\\d))"),
                    v -> {
                        String d = digitsOnly(v);
                        return d.length() >= 9 && d.length() <= 18 && !d.chars().allMatch(c -> c == d.charAt(0));
                    }, 1),
            new RegexDetector(PiiType.AADHAAR,
                    // One or two more groups of four on either side make it part of a card or another
                    // long number. A date, or three or more groups (a second ID), are separate values.
                    Pattern.compile("(?<!\\d)(?:(?<=\\d[-/.]\\d{1,2}[-/.]\\d{4} )|(?<=(?<!\\d)(?:\\d{4}[ -]){3})|(?<!(?<!\\d)\\d{4}[ -]))"
                            + "[2-9]\\d{3}[ -]?\\d{4}[ -]?\\d{4}(?!\\d)"
                            + "(?:(?= " + DATE + ")|(?=(?:[ -]\\d{4}){3}(?!\\d))|(?![ -]\\d{4}(?!\\d)))"),
                    v -> Checksums.verhoeffValid(digitsOnly(v))),
            // A 12-digit number (or a 16-digit Aadhaar Virtual ID) that the text itself calls an
            // Aadhaar is masked even when its check digit is wrong: a mistyped or made-up number is
            // still meant as one, and the label makes a false match unlikely.
            new RegexDetector(PiiType.AADHAAR,
                    Pattern.compile("(?i)(?<![A-Za-z])(?:a{1,2}dh{1,2}a{1,2}r|uidai)(?![A-Za-z])[^\\d\\n]{0,25}?"
                            + "(?<![\\d])(\\d{4}[ -]?\\d{4}[ -]?\\d{4}(?:[ -]?\\d{4})?)(?!\\d)"
                            // A short group after it means another kind of number; a date, phone or PIN code does not.
                            + "(?:(?= " + DATE + ")|(?![ -]\\d{1,4}(?!\\d)))"),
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
                    CardDetector::valid),
            new CardDetector(),
            new RegexDetector(PiiType.UPI,
                    Pattern.compile("(?<![\\w.@])(?<![\\w.@]-)[A-Za-z0-9][A-Za-z0-9._-]{1,255}@[A-Za-z]{2,64}(?![\\w@]|\\.[A-Za-z])"),
                    v -> true),
            new RegexDetector(PiiType.IFSC,
                    Pattern.compile("\\b[A-Z]{4}0[A-Z0-9]{6}\\b"),
                    v -> true),
            new RegexDetector(PiiType.PHONE,
                    Pattern.compile("(?<![\\d+])(?:\\+?91[ -]?|0)?[6-9]\\d{4}[ -]?\\d{5}(?![\\d])"),
                    v -> true),
            new AddressDetector(),
            new SecretDetector());

    /** Types whose shape is mostly digits, so part of a UUID can look like one. */
    private static final Set<PiiType> DIGIT_TYPES = Set.of(PiiType.AADHAAR, PiiType.CARD, PiiType.PHONE);

    private static final Pattern UUID = Pattern.compile(
            "(?<![A-Za-z0-9-])[0-9A-Fa-f]{8}-(?:[0-9A-Fa-f]{4}-){3}[0-9A-Fa-f]{12}(?![A-Za-z0-9-])");

    private PiiDetector() {
    }

    /** Same as {@link #detect(String, Set, List, NameFinder)} without deny-listed terms or names. */
    public static List<Match> detect(String text, Set<PiiType> enabled) {
        return detect(text, enabled, List.of(), NameFinder.OFF);
    }

    /** Same as {@link #detect(String, Set, List, NameFinder)} without names. */
    public static List<Match> detect(String text, Set<PiiType> enabled, List<String> customTerms) {
        return detect(text, enabled, customTerms, NameFinder.OFF);
    }

    /**
     * Returns non-overlapping matches ordered by position. When matches overlap the longest
     * wins; on equal length the type declared first in {@link PiiType} wins. A deny-listed
     * term and a secret are never cut: each is merged with a match it partly overlaps. Runs in
     * O(n log n) in the number of candidates, so dense input cannot make it quadratic.
     * {@code customTerms} are matched only when {@link PiiType#CUSTOM} is enabled, and
     * {@code nameFinder} is called only when {@link PiiType#PERSON} is. Names are settled after
     * every rule-based type: a rule match wins any overlap, and the rest of the name is still masked.
     *
     * @throws NameDetectionUnavailableException when {@link PiiType#PERSON} is enabled and
     *                                           {@code nameFinder} cannot answer
     */
    public static List<Match> detect(String text, Set<PiiType> enabled, List<String> customTerms, NameFinder nameFinder) {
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
        dropUuidParts(folded, candidates);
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
            if (c.type() == PiiType.SECRET || c.type() == PiiType.CUSTOM) {
                continue;
            }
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
        candidates.stream().filter(c -> c.type() == PiiType.CUSTOM).forEach(c -> addWhole(text, c, accepted));
        candidates.stream().filter(c -> c.type() == PiiType.SECRET).forEach(c -> addWhole(text, c, accepted));
        if (enabled.contains(PiiType.PERSON)) {
            List<Match> names = new ArrayList<>();
            new NameDetector(nameFinder).find(folded, text, names);
            addNames(text, names, accepted);
        }
        return List.copyOf(accepted.values());
    }

    /**
     * Adds a deny-listed term or a secret after the other rule-based matches are settled. Inside a
     * longer match it is already masked. Where it only partly overlaps one, both are masked as one
     * value of its type: in "app:pa$$word1@db.example.com" the tail also reads as an email, and
     * keeping only the longer match would send half the password. In the same way an address that
     * starts at "tower" would leave "acme" of the term "acme tower".
     */
    private static void addWhole(String text, Match whole, TreeMap<Integer, Match> accepted) {
        int start = whole.start();
        int end = whole.end();
        Map.Entry<Integer, Match> at = accepted.lowerEntry(end);
        while (at != null && at.getValue().end() > start) {
            Match m = at.getValue();
            if (m.start() <= start && m.end() >= end) {
                return;
            }
            start = Math.min(start, m.start());
            end = Math.max(end, m.end());
            accepted.remove(at.getKey());
            at = accepted.lowerEntry(end);
        }
        accepted.put(start, new Match(whole.type(), start, end, text.substring(start, end)));
    }

    /** Removes digit matches that are only a piece of a UUID, such as a request ID. */
    private static void dropUuidParts(String folded, List<Match> candidates) {
        if (candidates.stream().noneMatch(c -> DIGIT_TYPES.contains(c.type()))) {
            return;
        }
        TreeMap<Integer, Integer> uuids = new TreeMap<>();
        Matcher m = UUID.matcher(folded);
        while (m.find()) {
            uuids.put(m.start(), m.end());
        }
        candidates.removeIf(c -> {
            Map.Entry<Integer, Integer> uuid = DIGIT_TYPES.contains(c.type()) ? uuids.floorEntry(c.start()) : null;
            return uuid != null && c.end() <= uuid.getValue();
        });
    }

    /**
     * Adds model-found names after every rule-based match is settled. A rule match always wins,
     * but a name span is fuzzy and often only partly overlaps one ("Ravi Kumar" against the
     * deny-listed "Kumar Industries"), so the part of the name outside every accepted match is
     * still masked instead of being dropped with the overlap ("Ravi").
     */
    private static void addNames(String text, List<Match> names, TreeMap<Integer, Match> accepted) {
        for (Match name : names) {
            int cursor = name.start();
            Map.Entry<Integer, Match> before = accepted.floorEntry(name.start());
            if (before != null && before.getValue().end() > cursor) {
                cursor = before.getValue().end();
            }
            if (cursor >= name.end()) {
                continue; // wholly inside a rule match, such as a name inside an email address
            }
            // Accepted spans inside the name, in order; the name's pieces are the gaps between them.
            List<Match> inside = new ArrayList<>(accepted.subMap(cursor, true, name.end(), false).values());
            for (Match m : inside) {
                addNamePiece(text, cursor, m.start(), accepted);
                cursor = Math.max(cursor, m.end());
            }
            addNamePiece(text, cursor, name.end(), accepted);
        }
    }

    /** Masks {@code [from, to)} as a name, trimmed of spaces and punctuation, if two letters remain. */
    private static void addNamePiece(String text, int from, int to, TreeMap<Integer, Match> accepted) {
        int a = from;
        int b = to;
        while (a < b && !Character.isLetterOrDigit(text.charAt(a))) {
            a++;
        }
        while (b > a && !Character.isLetterOrDigit(text.charAt(b - 1)) && text.charAt(b - 1) != '.') {
            b--;
        }
        int letters = 0;
        for (int i = a; i < b; i++) {
            if (Character.isLetter(text.charAt(i))) {
                letters++;
            }
        }
        if (letters >= 2) {
            accepted.put(a, new Match(PiiType.PERSON, a, b, text.substring(a, b)));
        }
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
    public static String fold(String s) {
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
