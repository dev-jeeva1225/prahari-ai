package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ChecksumsTest {

    @Test
    void verhoeffAcceptsGeneratedCheckDigit() {
        String payload = "23456789012";
        String full = payload + Checksums.verhoeffCheckDigit(payload);
        assertThat(full).isEqualTo("234567890124");
        assertThat(Checksums.verhoeffValid(full)).isTrue();
    }

    @Test
    void verhoeffRejectsEverySingleDigitChange() {
        String valid = "234567890124";
        for (int i = 0; i < valid.length(); i++) {
            for (char d = '0'; d <= '9'; d++) {
                if (d == valid.charAt(i)) {
                    continue;
                }
                String mutated = valid.substring(0, i) + d + valid.substring(i + 1);
                assertThat(Checksums.verhoeffValid(mutated)).as(mutated).isFalse();
            }
        }
    }

    @Test
    void verhoeffRejectsAdjacentTransposition() {
        assertThat(Checksums.verhoeffValid("324567890124")).isFalse();
    }

    @Test
    void verhoeffRejectsNonDigits() {
        assertThat(Checksums.verhoeffValid("23456789012a")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4111111111111111", "5500000000000004", "378282246310005", "6011111111111117"})
    void luhnAcceptsKnownTestCards(String card) {
        assertThat(Checksums.luhnValid(card)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4111111111111112", "1234567812345678", "411111111111111x"})
    void luhnRejectsInvalid(String card) {
        assertThat(Checksums.luhnValid(card)).isFalse();
    }
}
