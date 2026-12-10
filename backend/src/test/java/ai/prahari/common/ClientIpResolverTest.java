package ai.prahari.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ClientIpResolverTest {

    private final ClientIpResolver oneProxy = new ClientIpResolver(1);

    @Test
    void usesTheEntryAppendedByTheTrustedProxy() {
        assertThat(oneProxy.resolve("203.0.113.7", "10.0.0.1")).isEqualTo("203.0.113.7");
    }

    @Test
    void ignoresAddressesTheClientPrepended() {
        assertThat(oneProxy.resolve("1.1.1.1, 9.9.9.9, 203.0.113.7", "10.0.0.1")).isEqualTo("203.0.113.7");
    }

    @Test
    void countsHopsFromTheRight() {
        assertThat(new ClientIpResolver(2).resolve("6.6.6.6, 203.0.113.7, 198.51.100.2", "10.0.0.1"))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void fallsBackToThePeerWithoutTheHeaderOrWithTooFewHops() {
        assertThat(oneProxy.resolve(null, "127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(oneProxy.resolve(" ", "127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(new ClientIpResolver(3).resolve("203.0.113.7", "127.0.0.1")).isEqualTo("127.0.0.1");
    }

    @Test
    void zeroHopsNeverTrustsTheHeader() {
        assertThat(new ClientIpResolver(0).resolve("203.0.113.7", "127.0.0.1")).isEqualTo("127.0.0.1");
    }

    @Test
    void rejectsMalformedEntries() {
        assertThat(oneProxy.resolve("1.1.1.1, <script>", "127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(oneProxy.resolve("x".repeat(100), "127.0.0.1")).isEqualTo("127.0.0.1");
        assertThat(oneProxy.resolve("2001:db8::1", "127.0.0.1")).isEqualTo("2001:db8::1");
    }

    @Test
    void negativeHopsAreAConfigurationError() {
        assertThatThrownBy(() -> new ClientIpResolver(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
