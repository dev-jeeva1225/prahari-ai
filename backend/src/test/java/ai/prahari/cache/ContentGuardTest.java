package ai.prahari.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class ContentGuardTest {

    @ParameterizedTest(name = "{0} | {1}")
    @CsvSource(delimiter = '|', value = {
            "what is the shipping policy?|what is the return policy?",
            "write a letter to my landlord ravi kumar|write a letter to my landlord amit shah",
            "how do I renew my car insurance|how do I renew my health insurance",
            "close my savings account|close my current account",
    })
    void swappedModifierIsAConflict(String cached, String incoming) {
        assertThat(ContentGuard.conflicts(incoming, cached, null)).isTrue();
    }

    @ParameterizedTest(name = "{0} | {1}")
    @CsvSource(delimiter = '|', value = {
            "How do I reset my password?|What are the steps to reset my password?",
            "How do I reset my password?|how can I reset my password",
            "What is the return policy?|What is your policy on returns?",
            "What is the interest rate on a savings account?|What interest does a savings account earn?",
            "reset UPI PIN|UPI PIN reset",
    })
    void paraphrasesPass(String cached, String incoming) {
        assertThat(ContentGuard.conflicts(incoming, cached, null)).isFalse();
    }

    @Test
    void cachedAnswerEchoingANameMissingFromTheNewPromptIsAConflict() {
        String cachedPrompt = "draft a rent reminder for tenant ravi";
        String cachedAnswer = "Dear Ravi, this is a reminder that rent is due on the 5th.";
        assertThat(ContentGuard.conflicts("draft a rent reminder for my tenant", cachedPrompt, cachedAnswer)).isTrue();
        assertThat(ContentGuard.conflicts("please draft a rent reminder for tenant ravi", cachedPrompt, cachedAnswer)).isFalse();
    }

    @Test
    void nullsAreSafe() {
        assertThat(ContentGuard.conflicts(null, "a", "b")).isFalse();
        assertThat(ContentGuard.conflicts("a", null, null)).isFalse();
    }
}
