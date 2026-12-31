package ai.prahari.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds Indian postal addresses that end in a 6-digit PIN code, such as
 * "Flat 302, Sai Residency, Madhapur, Hyderabad 500081".
 *
 * <p>A PIN code alone is not personal data, so a match needs address words before it. From each
 * PIN code the detector walks back over short segments separated by commas or line breaks, stops
 * at a sentence or clause boundary, and starts the address at the earliest segment that holds an
 * address word ("road", "nagar", "sector", ...) or a numbered unit ("Flat 302", "H.No 8-2-293").
 * A short house number in the segment just before ("14, 2nd Cross") is included too.
 *
 * <p>Rules that keep prose out: the words after the address start may not include function words
 * such as "to", "the" or "grew", so "revenue grew to 122001 units" is not an address. Numbered
 * units need a digit right after the word, so "Flat rate of 18%" is not one either.
 *
 * <p>Known gaps: addresses without any listed address word (regional words such as "Salai" are
 * not listed), and addresses without a PIN code.
 */
final class AddressDetector implements Detector {

    /**
     * A PIN code: six digits, optionally "560 038", not part of a longer number. A short group after
     * it continues the number; a date or a phone number does not.
     */
    private static final Pattern PIN = Pattern.compile("(?<!\\d[ -]?)[1-9]\\d{2} ?\\d{3}(?!\\d)"
            + "(?:(?= " + PiiDetector.DATE + ")|(?![ -]\\d{1,4}(?!\\d)))");

    /** A label between the place name and the PIN code: "Hyderabad, PIN: 500081", "Pin code - 500081". */
    private static final Pattern PIN_LABEL = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:"
            + "pin[ -]?code|postal[ -]?code|zip[ -]?code|(pin))(?: ?no\\.?)? {0,2}[:=.-]{0,2} {0,2}\\z");
    private static final int MAX_PIN_LABEL = 24;

    private static final Pattern WORD_CUE = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:"
            + "road|rd|street|lane|marg|nagar|colony|layout|sector|enclave|residency|apartments?|apts|society"
            + "|towers?|block|phase|stage|cross|village|vill|post|taluk|tehsil|mandal|district|dist|chowk"
            + "|bazaa?r|gali|mohalla|ward|extension|extn|near|opp|opposite|behind|floor|flr|building|bldg|complex"
            + ")(?![\\p{L}\\p{N}])");

    /** A unit word followed closely by a number: "Flat 302", "H.No 8-2-293", "Door No. 12-3-45", "Shop No 4". */
    private static final Pattern NUMBERED_CUE = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:"
            + "flat|house|h\\.? ?no\\.?|hno|plot|door|d\\.? ?no\\.?|room|shop"
            + ")(?![\\p{L}])[ .:#-]{0,3}(?:no\\.?[ .:#-]{0,2})?(?=[A-Za-z]?-?\\d)");

    /** Words that mark prose rather than an address, checked between the address start and the PIN code. */
    private static final Set<String> PROSE_WORDS = Set.of(
            "a", "an", "the", "to", "of", "is", "was", "are", "were", "be", "and", "or", "in", "for", "with",
            "from", "by", "on", "it", "this", "that", "has", "have", "had", "grew", "code", "id", "order",
            "invoice", "ref", "reference", "records", "units", "otp", "amount", "total", "rs", "inr");

    /** How far back from a PIN code an address may start. */
    private static final int MAX_WINDOW = 200;
    /** A longer comma-separated segment is prose, not an address line. */
    private static final int MAX_SEGMENT = 60;
    /** Longest house number taken from the segment before the first address word. */
    private static final int MAX_HOUSE_NUMBER = 12;
    /** More digits than this with nothing else are the end of a phone or another ID, not a house number. */
    private static final int MAX_HOUSE_DIGITS = 4;

    @Override
    public PiiType type() {
        return PiiType.ADDRESS;
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        Matcher pin = PIN.matcher(folded);
        while (pin.find()) {
            int start = addressStart(folded, pin.start());
            if (start < 0) {
                start = labelledStart(folded, pin.start());
            }
            if (start >= 0) {
                out.add(new PiiDetector.Match(PiiType.ADDRESS, start, pin.end(), original.substring(start, pin.end())));
            }
        }
    }

    /**
     * Where the address before a labelled PIN code begins, or -1. A bare "PIN" can also be a secret
     * number ("the building access PIN: 123456"), so the words between it and the last comma must
     * then be missing or start like a place name.
     */
    private static int labelledStart(String text, int pinStart) {
        Matcher label = PIN_LABEL.matcher(text).region(Math.max(0, pinStart - MAX_PIN_LABEL), pinStart);
        label.useTransparentBounds(true);
        if (!label.find()) {
            return -1;
        }
        int end = label.start();
        if (label.group(1) != null) {
            int sep = lastSeparator(text, Math.max(0, end - MAX_SEGMENT), end);
            if (sep < 0) {
                return -1;
            }
            int word = firstNonSpace(text, sep + 1, end);
            if (word < end && !Character.isUpperCase(text.charAt(word))) {
                return -1;
            }
        }
        return addressStart(text, end);
    }

    /** Where the address that ends with the PIN code at {@code pinStart} begins, or -1 if there is none. */
    private static int addressStart(String text, int pinStart) {
        int floor = boundaryBefore(text, pinStart);
        // Segments from the PIN code backwards: [from, to) ranges in the text.
        List<int[]> segments = new ArrayList<>();
        int to = pinStart;
        while (to > floor) {
            int sep = lastSeparator(text, floor, to);
            int from = sep < 0 ? floor : sep + 1;
            if (!segments.isEmpty() && text.substring(from, to).strip().length() > MAX_SEGMENT) {
                break;
            }
            segments.add(new int[] {from, to});
            if (sep < 0) {
                break;
            }
            to = sep;
        }
        if (segments.isEmpty()) {
            return -1;
        }
        // The earliest segment with an address word decides where the address starts.
        int cueSegment = -1;
        int anchor = -1;
        for (int i = 0; i < segments.size(); i++) {
            int[] s = segments.get(i);
            int cue = firstCue(text, s[0], s[1]);
            if (cue >= 0) {
                cueSegment = i;
                anchor = cue;
            }
        }
        if (cueSegment < 0) {
            return -1;
        }
        int[] seg = segments.get(cueSegment);
        int start = extendBack(text, seg[0], anchor);
        if (start == firstNonSpace(text, seg[0], seg[1]) && cueSegment + 1 < segments.size()) {
            int[] before = segments.get(cueSegment + 1);
            int house = trailingHouseNumber(text, before[0], before[1]);
            if (house >= 0) {
                start = house;
            }
        }
        // The PIN code's own segment must read like a place name, not a sentence.
        int[] pinSegment = segments.get(0);
        int checkFrom = cueSegment == 0 ? start : pinSegment[0];
        if (hasProseWord(text, checkFrom, pinStart)) {
            return -1;
        }
        return start;
    }

    /** First position after the nearest clause boundary before {@code pos}, within the window. */
    private static int boundaryBefore(String text, int pos) {
        int limit = Math.max(0, pos - MAX_WINDOW);
        for (int i = pos - 1; i >= limit; i--) {
            char c = text.charAt(i);
            if (c == ':' || c == ';' || c == '?' || c == '!') {
                return i + 1;
            }
            if (c == '\n' && i > 0 && text.charAt(i - 1) == '\n') {
                return i + 1;
            }
            if (c == '.' && i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1)) && !isAbbreviation(text, i)) {
                return i + 1;
            }
        }
        return limit;
    }

    /** "No.", "Rd.", "Opp." end with a dot but do not end a sentence. */
    private static boolean isAbbreviation(String text, int dot) {
        int i = dot - 1;
        while (i >= 0 && Character.isLetter(text.charAt(i))) {
            i--;
        }
        int letters = dot - 1 - i;
        return letters > 0 && letters <= 3;
    }

    private static int lastSeparator(String text, int from, int to) {
        for (int i = to - 1; i >= from; i--) {
            char c = text.charAt(i);
            if (c == ',' || c == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static int firstCue(String text, int from, int to) {
        int best = -1;
        for (Pattern p : List.of(WORD_CUE, NUMBERED_CUE)) {
            Matcher m = p.matcher(text).region(from, to);
            m.useTransparentBounds(true);
            if (m.find() && (best < 0 || m.start() < best)) {
                best = m.start();
            }
        }
        return best;
    }

    /**
     * Moves the start back over words that belong to the address name: capitalised words and
     * words with digits ("Sai Residency", "3rd Floor"). Stops at lower-case prose ("deliver to").
     */
    private static int extendBack(String text, int segStart, int anchor) {
        int start = anchor;
        int i = anchor;
        while (true) {
            int end = i;
            while (end > segStart && text.charAt(end - 1) == ' ') {
                end--;
            }
            int begin = end;
            while (begin > segStart && !Character.isWhitespace(text.charAt(begin - 1))) {
                begin--;
            }
            if (begin == end) {
                return start;
            }
            String word = text.substring(begin, end);
            if (!(hasDigit(word) || Character.isUpperCase(word.charAt(0))) || PROSE_WORDS.contains(lower(word))) {
                return start;
            }
            start = begin;
            i = begin;
        }
    }

    /** Start of the last word of a segment when it is a short house number ("14", "B-404", "22/7"), else -1. */
    private static int trailingHouseNumber(String text, int from, int to) {
        int end = to;
        while (end > from && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int begin = end;
        while (begin > from && !Character.isWhitespace(text.charAt(begin - 1))) {
            begin--;
        }
        String word = text.substring(begin, end);
        if (word.length() > MAX_HOUSE_DIGITS && word.chars().allMatch(Character::isDigit)) {
            return -1;
        }
        return !word.isEmpty() && word.length() <= MAX_HOUSE_NUMBER && hasDigit(word) ? begin : -1;
    }

    private static boolean hasProseWord(String text, int from, int to) {
        for (String word : text.substring(from, to).split("[\\s,.\\-/#()]+")) {
            if (!word.isEmpty() && PROSE_WORDS.contains(lower(word))) {
                return true;
            }
        }
        return false;
    }

    private static int firstNonSpace(String text, int from, int to) {
        int i = from;
        while (i < to && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
