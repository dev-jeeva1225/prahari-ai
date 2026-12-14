package ai.prahari.ask;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DocEmbeddingRepositoryTest {

    @Test
    void vectorLiteralRoundTrips() {
        float[] v = {0.25f, -1.5e-3f, 1f};
        assertThat(DocEmbeddingRepository.format(v)).isEqualTo("[0.25,-0.0015,1.0]");
        assertThat(DocEmbeddingRepository.parse(DocEmbeddingRepository.format(v))).containsExactly(v);
    }

    @Test
    void hashDependsOnTheEmbeddedText() {
        assertThat(DocsIndex.sha256("a")).hasSize(64).isNotEqualTo(DocsIndex.sha256("b"));
    }
}
