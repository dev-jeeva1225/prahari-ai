package ai.prahari.pii;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds a card number that has another number right next to it, such as an expiry date or CVV:
 * "4111 1111 1111 1111 12/29". The general card rule reads the whole digit run and fails the Luhn
 * check there, so this one looks only for the ways cards are written: 4-4-4-4, 4-6-5 (Amex),
 * 4-6-4 (Diners), or 13 to 19 digits together. After a failed check the search continues inside the
 * rejected text, because the card may start at the next group ("order 5 4111 1111 1111 1111").
 */
final class CardDetector implements Detector {

    /** Card numbers start with 2 to 6 or, for some RuPay ranges, 8. */
    private static final Pattern SHAPE = Pattern.compile("(?<!\\d)(?=[2-68])(?:"
            + "\\d{4}([ -])\\d{4}\\1\\d{4}\\1\\d{4}|\\d{4}([ -])\\d{6}\\2\\d{4,5}|\\d{13,19})(?!\\d)");

    @Override
    public PiiType type() {
        return PiiType.CARD;
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        Matcher m = SHAPE.matcher(folded);
        int from = 0;
        while (m.find(from)) {
            if (valid(m.group())) {
                out.add(new PiiDetector.Match(PiiType.CARD, m.start(), m.end(), original.substring(m.start(), m.end())));
                from = m.end();
            } else {
                from = m.start() + 1;
            }
        }
    }

    /** Luhn check digit, 13 to 19 digits. "0000 0000 0000 0000" passes Luhn but is a dummy, never a card. */
    static boolean valid(String value) {
        String d = PiiDetector.digitsOnly(value);
        return d.length() >= 13 && d.length() <= 19 && !d.chars().allMatch(c -> c == d.charAt(0))
                && Checksums.luhnValid(d);
    }
}
