package ai.prahari.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EntityFingerprintTest {

    private static String fp(String s) {
        return EntityFingerprint.of(s);
    }

    @Test
    void differentAmountsDiffer() {
        assertThat(fp("Transfer ₹500 to Ravi")).isNotEqualTo(fp("Transfer ₹5000 to Ravi"));
    }

    @Test
    void thousandsSeparatorsAreNormalized() {
        assertThat(fp("Pay 5,000 now")).isEqualTo(fp("Pay 5000 now"));
        assertThat(fp("Pay 1,00,000 now")).isEqualTo(fp("Pay 100000 now"));
    }

    @Test
    void differentNamesDiffer() {
        assertThat(fp("Transfer ₹500 to Ravi")).isNotEqualTo(fp("Transfer ₹500 to Sita"));
    }

    @Test
    void negationChangesFingerprint() {
        assertThat(fp("Can I cancel my order")).isNotEqualTo(fp("Can I not cancel my order"));
        assertThat(fp("I can cancel")).isNotEqualTo(fp("I can't cancel"));
        assertThat(fp("I don't want it")).isEqualTo(fp("I do not want it"));
    }

    @Test
    void orderIdsAndDatesAreCaptured() {
        assertThat(fp("Where is order ORD123")).isNotEqualTo(fp("Where is order ORD124"));
        assertThat(fp("Meeting on Monday")).isNotEqualTo(fp("Meeting on Tuesday"));
    }

    @Test
    void placeholdersEmailsAndUrlsAreCaptured() {
        assertThat(fp("verify [AADHAAR_1]")).contains("ph:[AADHAAR_1]");
        assertThat(fp("mail a@b.com")).isNotEqualTo(fp("mail c@d.com"));
        assertThat(fp("open https://a.example/x")).isNotEqualTo(fp("open https://a.example/y"));
    }

    @Test
    void sentenceStartCapitalizationAndCaseDoNotMatter() {
        assertThat(fp("How do I reset my password?")).isEqualTo(fp("how do I reset my password"));
        assertThat(fp("Reset password. Thanks")).isEqualTo(fp("reset password. thanks"));
        assertThat(fp("What are the steps to reset my password?")).isEmpty();
    }

    @Test
    void orderOfEntitiesCarriesMeaning() {
        assertThat(fp("Send 500 from Ravi to Amit")).isNotEqualTo(fp("Send 500 from Amit to Ravi"));
        assertThat(fp("Pay on 03/04/2025")).isNotEqualTo(fp("Pay on 04/03/2025"));
    }

    @Test
    void scaleWordsAndUnitsChangeTheAmount() {
        assertThat(fp("Transfer 5 lakh to Ravi")).isNotEqualTo(fp("Transfer 5 crore to Ravi"));
        assertThat(fp("Interest of 5% on the loan")).isNotEqualTo(fp("Interest of 5 on the loan"));
        assertThat(fp("Refund within 5 days")).isNotEqualTo(fp("Refund within 5 hours"));
        assertThat(fp("Upgrade to 10 GB")).isNotEqualTo(fp("Upgrade to 10 MB"));
    }

    @Test
    void currenciesAreBoundToTheirAmount() {
        assertThat(fp("Send ₹500 to Ravi")).isNotEqualTo(fp("Send $500 to Ravi"));
        assertThat(fp("Send ₹500 to Ravi")).isEqualTo(fp("Send Rs 500 to Ravi"));
        assertThat(fp("Send ₹500 to Ravi")).isEqualTo(fp("Send 500 rupees to Ravi"));
    }

    @Test
    void unitWordsWithoutANumberAreNeutral() {
        assertThat(fp("How many days does a refund take?")).isEqualTo(fp("How long does a refund take?"));
    }

    @Test
    void blankInput() {
        assertThat(fp("")).isEmpty();
        assertThat(fp(null)).isEmpty();
    }
}
