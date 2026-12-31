package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Bank accounts, postal addresses and deny-listed terms. */
class PiiCoverageTest {

    private static final Set<PiiType> ALL = PiiType.STANDARD;

    private static List<PiiDetector.Match> detect(String text) {
        return PiiDetector.detect(text, ALL);
    }

    private static List<PiiDetector.Match> ofType(String text, PiiType type) {
        return detect(text).stream().filter(m -> m.type() == type).toList();
    }

    // --- bank accounts --------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "account number 50100234567891|50100234567891",
            "A/c No. 123456789012 at the branch|123456789012",
            "savings a/c is 3201 4567 8901|3201 4567 8901",
            "Acct #: 001234567890|001234567890",
            "khata number 4022113456 hai|4022113456",
            "acc no 112233445566|112233445566",
            "account no - 918020045678123|918020045678123",
            "Acc. No. 501002345678|501002345678",
            "Acct. No. 501002345678|501002345678",
            "A/c. No.: 501002345678|501002345678",
            "account_number=501002345678|501002345678",
            "{\"account_number\": \"501002345678\"}|501002345678",
            "{\"accountNumber\":\"501002345678\"}|501002345678",
            "{\"beneficiaryAccountNo\": 501002345678}|501002345678",
            // Another number right after the account.
            "a/c 50100234567891 9876543210|50100234567891",
            "a/c 3201 4567 8901 9876543210|3201 4567 8901",
            "a/c 501002345678 01-01-1990|501002345678",
            "a/c 3201 4567 8902 01/01/1990|3201 4567 8902",
    })
    void labelledAccountNumbersAreFound(String text, String value) {
        assertThat(ofType(text, PiiType.ACCOUNT)).singleElement().satisfies(m -> {
            assertThat(m.value()).isEqualTo(value);
            assertThat(text.substring(m.start(), m.end())).isEqualTo(value);
        });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "Account balance is 450000 rupees",
            "Accounting code 4500123456 for Q3",
            "account 12345 was closed",
            "Your account was created on 12/03/2024",
            "account number 0000000000",
            "{\"account_id\": \"501002345678\"}",
            "accountant 501002345678",
            "order 50100234567891 shipped",
    })
    void unlabelledOrInvalidNumbersAreNotAccounts(String text) {
        assertThat(ofType(text, PiiType.ACCOUNT)).isEmpty();
    }

    @Test
    void labelledAccountWinsOverAnAadhaarShapedNumber() {
        // The same 12 digits pass the Aadhaar checksum, but the text calls them an account.
        String payload = "23456789012";
        String digits = payload + Checksums.verhoeffCheckDigit(payload);
        assertThat(detect("account number " + digits)).singleElement()
                .satisfies(m -> assertThat(m.type()).isEqualTo(PiiType.ACCOUNT));
        assertThat(detect("my id is " + digits)).singleElement()
                .satisfies(m -> assertThat(m.type()).isEqualTo(PiiType.AADHAAR));
    }

    // --- addresses ------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "Deliver to Flat 302, Sai Residency, Madhapur, Hyderabad 500081.|Flat 302, Sai Residency, Madhapur, Hyderabad 500081",
            "My address: H.No 8-2-293/82/A, Road No 5, Jubilee Hills, Hyderabad - 500033|H.No 8-2-293/82/A, Road No 5, Jubilee Hills, Hyderabad - 500033",
            "Ship it to 14, 2nd Cross, Indiranagar, Bengaluru 560038 please|14, 2nd Cross, Indiranagar, Bengaluru 560038",
            "Plot 9 Madhapur Hyderabad 500081|Plot 9 Madhapur Hyderabad 500081",
            "Door No. 12-3-45, Near Clock Tower, Secunderabad 500003|Door No. 12-3-45, Near Clock Tower, Secunderabad 500003",
            "Our office is at Sector 62, Noida 201 309|Sector 62, Noida 201 309",
            "Flat 302, Sai Residency, Hyderabad, PIN: 500081|Flat 302, Sai Residency, Hyderabad, PIN: 500081",
            "Flat 302, Sai Residency, Hyderabad PIN: 500081|Flat 302, Sai Residency, Hyderabad PIN: 500081",
            "Flat 302, Sai Residency, Hyderabad, Pin code 500081|Flat 302, Sai Residency, Hyderabad, Pin code 500081",
            "flat 302, mg road, pune postal code: 411001|flat 302, mg road, pune postal code: 411001",
            "Flat 302, MG Road, Pune 411001 9876543210|Flat 302, MG Road, Pune 411001",
            "Flat 302, MG Road, Pune 411001 01-01-1990|Flat 302, MG Road, Pune 411001",
    })
    void addressesEndingInAPinCodeAreFound(String text, String value) {
        assertThat(ofType(text, PiiType.ADDRESS)).singleElement().satisfies(m -> {
            assertThat(m.value()).isEqualTo(value);
            assertThat(text.substring(m.start(), m.end())).isEqualTo(value);
        });
    }

    @Test
    void addressMaySpanLines() {
        String text = "Address:\nFlat 5A, Lake View Enclave\nSalt Lake, Kolkata 700091";
        assertThat(ofType(text, PiiType.ADDRESS)).singleElement()
                .satisfies(m -> assertThat(m.value()).isEqualTo("Flat 5A, Lake View Enclave\nSalt Lake, Kolkata 700091"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "Pin code 560038",
            "Order 450021 shipped from the warehouse near the main road",
            "Road tax paid: 560038",
            "Batch 2, Phase 3 results: 500081 records processed",
            "Flat rate of 18%, valid till 31/12, code 400069",
            "We are near the end of Q3, revenue grew to 122001 units",
            "Thanks for visiting MG Road. Your OTP is 482913",
            "Reset the building access PIN: 482913",
            "For the main building, your new PIN: 482913",
    })
    void pinCodesWithoutAnAddressAreNotAddresses(String text) {
        assertThat(ofType(text, PiiType.ADDRESS)).isEmpty();
    }

    @Test
    void addressAndAccountInOneMessageAreSeparateMatches() {
        String text = "Refund to a/c 50100234567891, and courier the card to Flat 12, Rose Villa, Banjara Hills, Hyderabad 500034";
        assertThat(detect(text)).extracting(PiiDetector.Match::type).containsExactly(PiiType.ACCOUNT, PiiType.ADDRESS);
        assertThat(ofType(text, PiiType.ADDRESS)).singleElement()
                .satisfies(m -> assertThat(m.value()).isEqualTo("Flat 12, Rose Villa, Banjara Hills, Hyderabad 500034"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"98765 43210", "9876543210", "+91 98765 43210"})
    void phoneBeforeAnAddressIsNotReadAsItsHouseNumber(String phone) {
        assertThat(detect("Call " + phone + ", Flat 302, MG Road, Pune 411001")).extracting(PiiDetector.Match::value)
                .containsExactly(phone, "Flat 302, MG Road, Pune 411001");
    }

    @Test
    void manyPinCodesStayFast() {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < 1_048_576) {
            sb.append("Flat 1, MG Road, Pune 411001, ");
        }
        long start = System.nanoTime();
        List<PiiDetector.Match> matches = detect(sb.toString());
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertThat(matches).isNotEmpty();
        assertThat(ms).as("detect took %d ms", ms).isLessThan(3_000);
    }

    // --- deny-listed terms ----------------------------------------------------------------

    @Test
    void customTermsMatchWholeWordsIgnoringCase() {
        List<String> terms = List.of("Orion", "Project Orion", "acme corp");
        List<PiiDetector.Match> m = PiiDetector.detect(
                "Status of project orion for ACME Corp? Orionis is a star.", ALL, terms);
        assertThat(m).extracting(PiiDetector.Match::value).containsExactly("project orion", "ACME Corp");
        assertThat(m).allMatch(x -> x.type() == PiiType.CUSTOM);
    }

    @Test
    void customTermPartlyInsideAnAddressIsMaskedWhole() {
        String text = "Deliver to acme tower, mg road, pune 411001";
        assertThat(PiiDetector.detect(text, PiiType.STANDARD, List.of("acme tower"))).singleElement().satisfies(m -> {
            assertThat(m.type()).isEqualTo(PiiType.CUSTOM);
            assertThat(m.value()).isEqualTo("acme tower, mg road, pune 411001");
        });
    }

    @Test
    void customTermsNeedTheCustomTypeEnabled() {
        assertThat(PiiDetector.detect("Project Orion", EnumSet.of(PiiType.EMAIL), List.of("Orion"))).isEmpty();
        assertThat(PiiDetector.detect("Project Orion", ALL, List.of())).isEmpty();
        assertThat(PiiDetector.detect("Project Orion", ALL, List.of("  ", ""))).isEmpty();
    }

    @Test
    void customTermsAreQuotedNotTreatedAsRegex() {
        assertThat(PiiDetector.detect("price is a+b today, not aab", ALL, List.of("a+b")))
                .extracting(PiiDetector.Match::value).containsExactly("a+b");
    }

    // --- redaction and restore ------------------------------------------------------------

    @Test
    void newTypesRoundTripThroughRedaction() {
        RedactionSession s = new RedactionSession(ALL, List.of("Project Orion"), NameFinder.OFF);
        String original = "Project Orion refund to a/c 50100234567891, ship to Flat 302, Sai Residency, Hyderabad 500081";
        String redacted = s.redact(original);
        assertThat(redacted).isEqualTo("[CUSTOM_1] refund to a/c [ACCOUNT_1], ship to [ADDRESS_1]");
        assertThat(s.restore(redacted)).isEqualTo(original);
    }

    @Test
    void sameAddressWrittenDifferentlySharesAPlaceholder() {
        RedactionSession s = new RedactionSession(ALL);
        assertThat(s.redact("Flat 3, MG  Road, Pune 411001")).isEqualTo("[ADDRESS_1]");
        assertThat(s.redact("flat 3, mg road, pune 411001")).isEqualTo("[ADDRESS_1]");
    }

    @Test
    void everyTypeNameFitsThePlaceholderBound() {
        for (PiiType t : PiiType.values()) {
            assertThat(t.name()).matches("[A-Z]{1,7}");
            assertThat(("[" + t.name() + "_999999]").length()).isLessThanOrEqualTo(RedactionSession.MAX_PLACEHOLDER_LENGTH);
            assertThat(RedactionSession.PLACEHOLDER.matcher("[" + t.name() + "_1]").matches()).isTrue();
        }
    }
}
