package ai.prahari.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SecretsCheckTest {

    private static final String STRONG_A = "q7Vf9kLmN2pR4sT6uW8xY0zA1bC3dE5gH7jK9";
    private static final String STRONG_B = "Zx8Cv6Bn4Mq2Wd0Ef9Rt7Gy5Hu3Ji1Ko8Lp6As";

    private static PrahariProperties props(String pepper, String jwt, boolean production) {
        return new PrahariProperties(1, 1, 88.0, new PrahariProperties.Security(pepper, jwt, Duration.ofHours(1), production),
                null, null, null, Map.of(), Map.of(), null, null, null);
    }

    @Test
    void productionRefusesTheShippedDefaults() {
        assertThatThrownBy(() -> new SecretsCheck(props("local-dev-pepper-change-me",
                "local-dev-jwt-secret-change-me-at-least-32-bytes", true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jwt-secret is a published development default")
                .hasMessageContaining("key-pepper is a published development default");
    }

    @Test
    void productionRefusesMissingShortOrReusedSecrets() {
        assertThatThrownBy(() -> new SecretsCheck(props(null, STRONG_A, true))).hasMessageContaining("key-pepper is not set");
        assertThatThrownBy(() -> new SecretsCheck(props("short", STRONG_A, true))).hasMessageContaining("shorter than 32 bytes");
        assertThatThrownBy(() -> new SecretsCheck(props(STRONG_A, STRONG_A, true))).hasMessageContaining("same value");
        assertThatThrownBy(() -> new SecretsCheck(props(STRONG_A, "please-change-me-" + STRONG_B, true)))
                .hasMessageContaining("published development default");
    }

    @Test
    void productionStartsWithStrongDistinctSecrets() {
        assertThatCode(() -> new SecretsCheck(props(STRONG_A, STRONG_B, true))).doesNotThrowAnyException();
    }

    @Test
    void developmentOnlyWarns() {
        assertThatCode(() -> new SecretsCheck(props("local-dev-pepper-change-me",
                "local-dev-jwt-secret-change-me-at-least-32-bytes", false))).doesNotThrowAnyException();
        assertThat(SecretsCheck.problems(props(STRONG_A, STRONG_B, false).security())).isEmpty();
    }
}
