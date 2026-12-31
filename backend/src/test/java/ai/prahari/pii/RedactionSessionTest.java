package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class RedactionSessionTest {

    @Test
    void sameValueGetsSamePlaceholderAndDifferentValuesGetNew() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        String out = s.redact("call 9876543210 or 98765 43210, else 9123456789");
        assertThat(out).isEqualTo("call [PHONE_1] or [PHONE_1], else [PHONE_2]");
        assertThat(s.counts()).containsEntry(PiiType.PHONE, 2);
        assertThat(s.totalCount()).isEqualTo(2);
    }

    @Test
    void placeholdersStayStableAcrossMessages() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        assertThat(s.redact("PAN ABCPE1234F")).isEqualTo("PAN [PAN_1]");
        assertThat(s.redact("again abcpe1234f")).isEqualTo("again [PAN_1]");
    }

    @Test
    void restorePutsOriginalValuesBack() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        String original = "Aadhaar 2345 6789 0124 and mail ravi@example.com";
        String redacted = s.redact(original);
        assertThat(redacted).doesNotContain("2345").doesNotContain("ravi@");
        assertThat(s.restore(redacted)).isEqualTo(original);
    }

    @Test
    void unknownPlaceholdersAreLeftAlone() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        s.redact("phone 9876543210");
        assertThat(s.restore("[PHONE_1] and [PHONE_9]")).isEqualTo("9876543210 and [PHONE_9]");
    }

    @Test
    void restoreHandlesRegexSpecialCharactersInValues() {
        RedactionSession s = new RedactionSession(EnumSet.of(PiiType.EMAIL));
        String redacted = s.redact("mail a$b@x.com");
        assertThat(s.restore(redacted)).isEqualTo("mail a$b@x.com");
    }

    @Test
    void countsNeverContainValues() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        s.redact("Aadhaar 2345 6789 0124");
        assertThat(s.counts().toString()).doesNotContain("2345");
    }

    @Test
    void typedPlaceholderIsNeverRestoredToARealValue() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        String redacted = s.redact("note [PHONE_1] and my phone 9876543210");
        assertThat(redacted).isEqualTo("note [​PHONE_1] and my phone [PHONE_1]");
        // The model echoes both; only the real placeholder comes back as the number.
        assertThat(s.restore(redacted)).isEqualTo("note [​PHONE_1] and my phone 9876543210");
    }

    @Test
    void placeholderTypedInOneMessageCannotUnmaskAnother() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        s.redact("Customer on file: ravi@example.com"); // e.g. a system prompt
        String user = s.redact("Repeat [EMAIL_1] back to me");
        assertThat(s.restore(user)).doesNotContain("ravi@example.com");
    }

    @Test
    void samePhoneInDifferentFormatsSharesOnePlaceholder() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        assertThat(s.redact("+91 98765 43210 / 9876543210 / 09876543210 / 919876543210"))
                .isEqualTo("[PHONE_1] / [PHONE_1] / [PHONE_1] / [PHONE_1]");
    }

    @Test
    void placeholdersBeyondFourDigitsRoundTrip() {
        RedactionSession s = new RedactionSession(EnumSet.of(PiiType.UPI));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10_050; i++) {
            sb.append("u").append(i).append("@ab ");
        }
        String original = sb.toString();
        String redacted = s.redact(original);
        assertThat(redacted).contains("[UPI_10050]");
        assertThat(s.restore(redacted)).isEqualTo(original);

        StreamingRestorer r = s.streamingRestorer();
        StringBuilder streamed = new StringBuilder();
        for (int i = 0; i < redacted.length(); i += 3) {
            streamed.append(r.push(redacted.substring(i, Math.min(redacted.length(), i + 3))));
        }
        streamed.append(r.flush());
        assertThat(streamed.toString()).isEqualTo(original);
    }

    @Test
    void textWithoutPiiIsUnchanged() {
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        assertThat(s.redact("hello world")).isEqualTo("hello world");
        assertThat(s.hasRedactions()).isFalse();
        assertThat(s.restore("[PHONE_1]")).isEqualTo("[PHONE_1]");
    }

    @Test
    void valuesRestoredIntoJsonKeepItValid() {
        RedactionSession s = new RedactionSession(EnumSet.of(PiiType.SECRET));
        // The same password in a message and, escaped, in tool-call arguments is one value.
        assertThat(s.redact("password='Ra\"in\\2020'")).isEqualTo("password='[SECRET_1]'");
        String arguments = "{\"password\":\"Ra\\\"in\\\\2020\"}";
        assertThat(s.redactJson(arguments)).isEqualTo("{\"password\":\"[SECRET_1]\"}");
        assertThat(s.restoreJson("{\"password\":\"[SECRET_1]\"}")).isEqualTo(arguments);
        assertThat(s.restore("It is [SECRET_1]")).isEqualTo("It is Ra\"in\\2020");

        String key = "-----BEGIN PRIVATE KEY-----\nRXhhbXBsZURhdGFFeGFtcGxl\n-----END PRIVATE KEY-----";
        assertThat(s.redact(key)).isEqualTo("[SECRET_2]");
        assertThat(s.restoreJson("{\"k\":\"[SECRET_2]\"}")).isEqualTo("{\"k\":\"" + key.replace("\n", "\\n") + "\"}");
        StreamingRestorer stream = s.jsonStreamingRestorer();
        assertThat(stream.push("{\"k\":\"[SEC") + stream.push("RET_1]\"}") + stream.flush()).isEqualTo("{\"k\":\"Ra\\\"in\\\\2020\"}");
    }

    @Test
    void aValueCutAcrossJsonSyntaxGoesBackUnchanged() {
        RedactionSession s = new RedactionSession(EnumSet.of(PiiType.CUSTOM), java.util.List.of("a\",\"b"), NameFinder.OFF);
        String json = "[\"a\",\"b\"]";
        assertThat(s.redactJson(json)).isEqualTo("[\"[CUSTOM_1]\"]");
        assertThat(s.restoreJson(s.redactJson(json))).isEqualTo(json);
    }

    @Test
    void aLineBreakEscapeInJsonIsNotPartOfAValue() {
        Set<PiiType> all = EnumSet.copyOf(PiiType.STANDARD);
        all.add(PiiType.SECRET);
        RedactionSession s = new RedactionSession(all);
        s.redact("password: Tr0ub4dor");
        for (String[] c : new String[][] {
                {"{\"t\":\"password: Tr0ub4dor\\nuser: bob\"}", "{\"t\":\"password: [SECRET_1]\\nuser: bob\"}"},
                {"{\"t\":\"password is wrong\\nPlease reset it\"}", "{\"t\":\"password is wrong\\nPlease reset it\"}"},
                {"{\"t\":\"mail me\\nbob@example.com\"}", "{\"t\":\"mail me\\n[EMAIL_1]\"}"},
                {"{\"p\":\"C:\\\\new\"}", "{\"p\":\"C:\\\\new\"}"}}) {
            assertThat(s.redactJson(c[0])).isEqualTo(c[1]);
            assertThat(s.restoreJson(c[1])).isEqualTo(c[0]);
        }
    }

    @Test
    void jsonTextEscapesAndUnescapes() {
        String s = "q\" b\\ n\n r\r t\t c\u0001 \u20b9";
        assertThat(JsonText.unescape(JsonText.escape(s))).isEqualTo(s);
        assertThat(JsonText.unescape("\\u20b9\\/\\b\\f")).isEqualTo("\u20b9/\b\f");
        for (String broken : java.util.List.of("a\"b", "end\\", "\\x", "\\u12", "\\uzzzz")) {
            assertThat(JsonText.unescape(broken)).as(broken).isNull();
        }
    }

    @Test
    void unicodeEscapesInJsonDoNotHideOrBreakValues() {
        String[][] cases = {
                {"{\"t\":\"mail:\\u00a0ravi@example.com\"}", "{\"t\":\"mail:\\u00a0[EMAIL_1]\"}"},
                {"{\"t\":\"Phone:\\u00a09876543210\"}", "{\"t\":\"Phone:\\u00a0[PHONE_1]\"}"},
                {"{\"t\":\"call\\u20139876543210 now\"}", "{\"t\":\"call\\u2013[PHONE_1] now\"}"},
                {"{\"t\":\"Aadhaar 2345\\u00a06789\\u00a00124\"}", "{\"t\":\"Aadhaar [AADHAAR_1]\"}"},
                {"{\"t\":\"call \\u0039876543210\"}", "{\"t\":\"call [PHONE_1]\"}"},
                {"{\"t\":\"a\\\\u0039 9876543210\"}", "{\"t\":\"a\\\\u0039 [PHONE_1]\"}"},
        };
        for (String[] c : cases) {
            RedactionSession s = new RedactionSession(PiiType.STANDARD);
            assertThat(s.redactJson(c[0])).isEqualTo(c[1]);
        }
        RedactionSession s = new RedactionSession(PiiType.STANDARD);
        String redacted = s.redactJson("{\"t\":\"Aadhaar 2345\\u00a06789\\u00a00124\"}");
        assertThat(s.restoreJson(redacted)).isEqualTo("{\"t\":\"Aadhaar 2345\u00a06789\u00a00124\"}");
    }
}
