package ai.prahari.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskEmailTest {

    @Test
    void keepsTheFirstLetterAndTheDomain() {
        assertThat(TenantBootstrap.maskEmail("owner@prahari.local")).isEqualTo("o***@prahari.local");
    }

    @Test
    void hidesValuesThatAreNotEmails() {
        assertThat(TenantBootstrap.maskEmail("no-at-sign")).isEqualTo("***");
        assertThat(TenantBootstrap.maskEmail("@prahari.local")).isEqualTo("***");
    }
}
