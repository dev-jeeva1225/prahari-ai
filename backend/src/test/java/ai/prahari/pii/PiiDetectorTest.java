package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PiiDetectorTest {

    private static final Set<PiiType> ALL = EnumSet.allOf(PiiType.class);

    private static List<PiiDetector.Match> detect(String text) {
        return PiiDetector.detect(text, ALL);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "My Aadhaar is 2345 6789 0124 ok|AADHAAR|2345 6789 0124",
            "aadhaar 234567890124.|AADHAAR|234567890124",
            "PAN: ABCPE1234F|PAN|ABCPE1234F",
            "card 4111 1111 1111 1111 expires|CARD|4111 1111 1111 1111",
            "pay to ravi.kumar@okaxis now|UPI|ravi.kumar@okaxis",
            "mail ravi@example.com please|EMAIL|ravi@example.com",
            "IFSC HDFC0001234 branch|IFSC|HDFC0001234",
            "call +91 98765 43210 today|PHONE|+91 98765 43210",
            "call 9876543210|PHONE|9876543210",
            "call 09876543210|PHONE|09876543210",
    })
    void detectsEachType(String text, PiiType type, String value) {
        assertThat(detect(text)).singleElement().satisfies(m -> {
            assertThat(m.type()).isEqualTo(type);
            assertThat(m.value()).isEqualTo(value);
            assertThat(text.substring(m.start(), m.end())).isEqualTo(value);
        });
    }

    @Test
    void twelveDigitNumberFailingVerhoeffIsNotAadhaar() {
        assertThat(detect("order 234567890125 shipped")).isEmpty();
    }

    @Test
    void aadhaarCannotStartWithZeroOrOne() {
        String payload = "13456789012";
        String valid = payload + Checksums.verhoeffCheckDigit(payload);
        assertThat(detect("id " + valid)).isEmpty();
    }

    @Test
    void phoneInsideLongerDigitRunIsIgnored() {
        assertThat(detect("ref 1239876543210456")).noneMatch(m -> m.type() == PiiType.PHONE);
    }

    @Test
    void phoneMustStartWithSixToNine() {
        assertThat(detect("code 5876543210")).isEmpty();
    }

    @Test
    void panWithInvalidHolderTypeIsIgnored() {
        assertThat(detect("PAN ABCXE1234F")).isEmpty();
    }

    @Test
    void cardFailingLuhnIsIgnored() {
        assertThat(detect("card 4111 1111 1111 1112")).isEmpty();
    }

    @Test
    void emailIsNotAlsoReportedAsUpi() {
        assertThat(detect("write to a.b@gmail.com")).singleElement()
                .satisfies(m -> assertThat(m.type()).isEqualTo(PiiType.EMAIL));
    }

    @Test
    void upiWithPhoneNumberHandleIsOneUpiMatch() {
        assertThat(detect("send to 9876543210@ybl")).singleElement().satisfies(m -> {
            assertThat(m.type()).isEqualTo(PiiType.UPI);
            assertThat(m.value()).isEqualTo("9876543210@ybl");
        });
    }

    @Test
    void multipleMatchesAreOrderedAndNonOverlapping() {
        List<PiiDetector.Match> matches = detect("PAN ABCPE1234F, phone 9876543210, mail x@y.in");
        assertThat(matches).extracting(PiiDetector.Match::type)
                .containsExactly(PiiType.PAN, PiiType.PHONE, PiiType.EMAIL);
        for (int i = 1; i < matches.size(); i++) {
            assertThat(matches.get(i).start()).isGreaterThanOrEqualTo(matches.get(i - 1).end());
        }
    }

    @Test
    void onlyEnabledTypesAreDetected() {
        assertThat(PiiDetector.detect("PAN ABCPE1234F phone 9876543210", EnumSet.of(PiiType.PHONE)))
                .extracting(PiiDetector.Match::type).containsExactly(PiiType.PHONE);
        assertThat(PiiDetector.detect("PAN ABCPE1234F", Set.of())).isEmpty();
    }

    @Test
    void validGstinIsMaskedWholeAsPan() {
        String gstin = "27ABCPE1234F1Z" + Checksums.gstinCheckChar("27ABCPE1234F1Z");
        assertThat(detect("GSTIN " + gstin + " registered")).singleElement().satisfies(m -> {
            assertThat(m.type()).isEqualTo(PiiType.PAN);
            assertThat(m.value()).isEqualTo(gstin);
        });
    }

    @Test
    void panInsideGstinWithBadCheckCharacterIsStillFound() {
        String first14 = "27ABCPE1234F1Z";
        char wrong = Checksums.gstinCheckChar(first14) == '5' ? '6' : '5';
        assertThat(detect("GSTIN " + first14 + wrong)).singleElement().satisfies(m -> {
            assertThat(m.type()).isEqualTo(PiiType.PAN);
            assertThat(m.value()).isEqualTo("ABCPE1234F");
        });
    }

    @Test
    void gstinChecksumMatchesPublishedSamples() {
        assertThat(Checksums.gstinValid("27AAPFU0939F1ZV")).isTrue();
        assertThat(Checksums.gstinValid("27AAPFU0939F1ZW")).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "call 919876543210 now|919876543210",
            "call 91 98765 43210 now|91 98765 43210",
            "call 98765 43210 now|98765 43210",
            "call +91‑98765‑43210 now|+91‑98765‑43210",
            "call ９８７６５４３２１０ now|９８７６５４３２１０",
            "call ९८७६५४३२१० now|९८७६५४३२१०",
    })
    void phoneVariantsAreDetectedAsWritten(String text, String value) {
        assertThat(detect(text)).singleElement().satisfies(m -> {
            assertThat(m.type()).isIn(PiiType.PHONE, PiiType.AADHAAR);
            assertThat(m.value()).isEqualTo(value);
        });
    }

    @Test
    void aadhaarWithNonBreakingSpacesIsDetected() {
        assertThat(detect("Aadhaar 2345 6789 0124")).singleElement()
                .satisfies(m -> assertThat(m.type()).isEqualTo(PiiType.AADHAAR));
    }

    @Test
    void denseInputStaysFast() {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (sb.length() < 1_048_576) {
            sb.append('x').append(i++).append("@ab ");
        }
        long start = System.nanoTime();
        List<PiiDetector.Match> matches = detect(sb.toString());
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertThat(matches).hasSizeGreaterThan(100_000);
        assertThat(ms).as("detect took %d ms", ms).isLessThan(3_000);
    }

    @Test
    void plainTextHasNoMatches() {
        assertThat(detect("How do I reset my password? It has been 3 days.")).isEmpty();
        assertThat(detect("")).isEmpty();
        assertThat(detect(null)).isEmpty();
    }
}
