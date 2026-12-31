package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PiiDetectorTest {

    private static final Set<PiiType> ALL = PiiType.STANDARD;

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

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            // The user's own example: a 16-digit number (an Aadhaar Virtual ID shape) labelled Aadhaar.
            "can you check whether this aadhar number - 8645 5678 4563 2378 is linked|8645 5678 4563 2378",
            // 12 digits with a wrong Verhoeff digit, but the text calls it an Aadhaar.
            "My Aadhaar is 234567890125|234567890125",
            "AADHAAR NO: 1234-5678-9012|1234-5678-9012",
            "adhar card 1111 2222 3333 please|1111 2222 3333",
            "UIDAI VID 9123 4567 8912 3456|9123 4567 8912 3456",
    })
    void numberLabelledAadhaarIsMaskedWithoutChecksum(String text, String value) {
        assertThat(detect(text)).filteredOn(m -> m.type() == PiiType.AADHAAR).singleElement()
                .satisfies(m -> {
                    assertThat(m.value()).isEqualTo(value);
                    assertThat(text.substring(m.start(), m.end())).isEqualTo(value);
                });
    }

    @Test
    void unlabelledNumbersStillNeedTheChecksum() {
        assertThat(detect("order 234567890125 shipped, ref 8645 5678 4563 2378")).isEmpty();
        // The label must be close: a number far from the word is not taken as an Aadhaar.
        assertThat(detect("Aadhaar KYC is done. Your order reference for the parcel is 234567890125"))
                .noneMatch(m -> m.type() == PiiType.AADHAAR);
        // Other digit counts next to the label are not Aadhaar numbers.
        assertThat(detect("Aadhaar ending 4321")).isEmpty();
        assertThat(detect("Aadhaar 1234 5678 9012 3")).isEmpty();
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

    @Test
    void digitsInsideAUuidAreNotACardAadhaarOrPhone() {
        assertThat(detect("nil uuid 00000000-0000-0000-0000-000000000000")).isEmpty();
        // Each group below passes a card, Aadhaar or phone rule on its own.
        assertThat(detect("request 41111111-1111-1111-8111-987654321012 failed")).isEmpty();
        assertThat(detect("id 550e8400-e29b-41d4-a716-" + "23456789012" + Checksums.verhoeffCheckDigit("23456789012")))
                .isEmpty();
        assertThat(detect("550e8400-e29b-41d4-a716-446655440000 paid with 4111-1111-1111-1111")).singleElement()
                .satisfies(m -> assertThat(m.type()).isEqualTo(PiiType.CARD));
    }

    @Test
    void allZerosIsNotACard() {
        assertThat(detect("dummy 0000 0000 0000 0000")).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            // Expiry date and CVV after the card, or another number before it.
            "card 4111 1111 1111 1111 12/29|CARD|4111 1111 1111 1111",
            "4111111111111111 12/29 123|CARD|4111111111111111",
            "card 4111-1111-1111-1111 123|CARD|4111-1111-1111-1111",
            "card 4111 1111 1111 1111 1229|CARD|4111 1111 1111 1111",
            "order 5 4111 1111 1111 1111|CARD|4111 1111 1111 1111",
            "amex 3782 822463 10005 12/29|CARD|3782 822463 10005",
            "Aadhaar 234567890124 9876543210|AADHAAR|234567890124",
            "id 2345 6789 0124 98765 43210|AADHAAR|2345 6789 0124",
            "id 2345 6789 0124 01-01-1990|AADHAAR|2345 6789 0124",
            "id 2345 6789 0124 1990-01-01|AADHAAR|2345 6789 0124",
            "DOB 01-01-1990 234567890124|AADHAAR|234567890124",
            "DOB 01/01/1990 2345 6789 0124|AADHAAR|2345 6789 0124",
            // Wrong check digit: the label alone decides.
            "Aadhaar 1234 5678 9012 9876543210|AADHAAR|1234 5678 9012",
            "Aadhaar 1234 5678 9012 01/01/1990|AADHAAR|1234 5678 9012",
            "UPI ID:-ravi@okaxis|UPI|ravi@okaxis",
    })
    void valueNextToAnotherNumberOrSeparatorIsFound(String text, PiiType type, String value) {
        assertThat(detect(text)).filteredOn(m -> m.type() == type).singleElement().satisfies(m -> {
            assertThat(m.value()).isEqualTo(value);
            assertThat(text.substring(m.start(), m.end())).isEqualTo(value);
        });
    }

    @Test
    void twoCardsInARowAreTwoMatches() {
        assertThat(detect("4111 1111 1111 1111 5555 5555 5555 4444")).extracting(PiiDetector.Match::value)
                .containsExactly("4111 1111 1111 1111", "5555 5555 5555 4444");
    }

    @Test
    void groupedIdsInARowAreSeparateMatches() {
        assertThat(detect("2345 6789 0124 2345 6789 0124")).extracting(PiiDetector.Match::value)
                .containsExactly("2345 6789 0124", "2345 6789 0124");
        assertThat(detect("5555 5555 5555 4444 2345 6789 0124")).extracting(PiiDetector.Match::type)
                .containsExactly(PiiType.CARD, PiiType.AADHAAR);
        assertThat(detect("2345 6789 0124 4111 1111 1111 1111")).extracting(PiiDetector.Match::type)
                .containsExactly(PiiType.AADHAAR, PiiType.CARD);
    }

    @Test
    void partOfALongerGroupedNumberIsNotAnAadhaar() {
        // The first 12 digits pass the Aadhaar checksum, but four more make it a 16-digit number.
        assertThat(detect("ref 2345 6789 0124 1111")).noneMatch(m -> m.type() == PiiType.AADHAAR);
        assertThat(detect("ref 1111 2345 6789 0124")).noneMatch(m -> m.type() == PiiType.AADHAAR);
        assertThat(detect("Aadhaar 1234 5678 9012 3")).isEmpty();
    }

    @Test
    void cardsNextToNumbersFailingLuhnAreIgnored() {
        assertThat(detect("ref 4111 1111 1111 1112 12/29")).isEmpty();
    }

    @Test
    void longRunsOfDigitGroupsStayFast() {
        for (String unit : List.of("4111 ", "4111 1111 1111 1112 ", "Aadhaar 1234 ", "a/c no 12 ", "account - ", "acc-", "1-1-1990 ")) {
            String text = unit.repeat(1_048_576 / unit.length());
            long start = System.nanoTime();
            detect(text);
            long ms = (System.nanoTime() - start) / 1_000_000;
            assertThat(ms).as("detect took %d ms for '%s'", ms, unit).isLessThan(3_000);
        }
    }
}
