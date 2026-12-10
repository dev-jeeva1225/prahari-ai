package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

class RedactionSessionTest {

    @Test
    void sameValueGetsSamePlaceholderAndDifferentValuesGetNew() {
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
        String out = s.redact("call 9876543210 or 98765 43210, else 9123456789");
        assertThat(out).isEqualTo("call [PHONE_1] or [PHONE_1], else [PHONE_2]");
        assertThat(s.counts()).containsEntry(PiiType.PHONE, 2);
        assertThat(s.totalCount()).isEqualTo(2);
    }

    @Test
    void placeholdersStayStableAcrossMessages() {
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
        assertThat(s.redact("PAN ABCPE1234F")).isEqualTo("PAN [PAN_1]");
        assertThat(s.redact("again abcpe1234f")).isEqualTo("again [PAN_1]");
    }

    @Test
    void restorePutsOriginalValuesBack() {
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
        String original = "Aadhaar 2345 6789 0124 and mail ravi@example.com";
        String redacted = s.redact(original);
        assertThat(redacted).doesNotContain("2345").doesNotContain("ravi@");
        assertThat(s.restore(redacted)).isEqualTo(original);
    }

    @Test
    void unknownPlaceholdersAreLeftAlone() {
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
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
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
        s.redact("Aadhaar 2345 6789 0124");
        assertThat(s.counts().toString()).doesNotContain("2345");
    }

    @Test
    void textWithoutPiiIsUnchanged() {
        RedactionSession s = new RedactionSession(EnumSet.allOf(PiiType.class));
        assertThat(s.redact("hello world")).isEqualTo("hello world");
        assertThat(s.hasRedactions()).isFalse();
        assertThat(s.restore("[PHONE_1]")).isEqualTo("[PHONE_1]");
    }
}
