package ai.prahari.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StoredContentLimitsTest {

    @Test
    void shortTextIsStoredUnchanged() {
        assertThat(GatewayService.truncateForStorage(null)).isNull();
        assertThat(GatewayService.truncateForStorage("hello")).isEqualTo("hello");
        String exact = "a".repeat(GatewayService.MAX_STORED_CHARS);
        assertThat(GatewayService.truncateForStorage(exact)).isSameAs(exact);
    }

    @Test
    void longTextIsCutAndMarked() {
        String stored = GatewayService.truncateForStorage("a".repeat(1_000_000));
        assertThat(stored).hasSize(GatewayService.MAX_STORED_CHARS + GatewayService.TRUNCATION_MARKER.length());
        assertThat(stored).endsWith("[truncated]");
    }

    @Test
    void neverSplitsASurrogatePair() {
        // An emoji is two chars; put its first half exactly at the cut.
        String text = "a".repeat(GatewayService.MAX_STORED_CHARS - 1) + "😀" + "tail";
        String stored = GatewayService.truncateForStorage(text);
        String kept = stored.substring(0, stored.length() - GatewayService.TRUNCATION_MARKER.length());
        assertThat(kept).hasSize(GatewayService.MAX_STORED_CHARS - 1);
        assertThat(Character.isHighSurrogate(kept.charAt(kept.length() - 1))).isFalse();
    }

    @Test
    void maskingBeforeTruncationLeavesNoPartialPii() {
        // A PAN straddling the cut: masked first, so no raw fragment can survive the truncation.
        String text = "x".repeat(GatewayService.MAX_STORED_CHARS - 5) + " ABCPE1234F";
        String stored = GatewayService.truncateForStorage(GatewayService.maskForStorage(text, ai.prahari.pii.PiiType.STANDARD));
        assertThat(stored).doesNotContain("ABCPE").doesNotContain("1234F");
    }
}
