package ai.prahari.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LocalOnnxEmbeddingProviderTest {

    @Test
    void meanPoolAveragesOnlyTheTokensTheMaskKeeps() {
        float[][] tokens = {
                {1f, 2f},
                {3f, 6f},
                {100f, 100f}, // padding: masked out
        };

        float[] pooled = LocalOnnxEmbeddingProvider.meanPool(tokens, new long[] {1, 1, 0});

        assertThat(pooled).containsExactly(2f, 4f);
    }

    @Test
    void meanPoolOfAnAllPaddingInputIsZeroNotNaN() {
        float[] pooled = LocalOnnxEmbeddingProvider.meanPool(new float[][] {{5f, 5f}}, new long[] {0});

        assertThat(pooled).containsExactly(0f, 0f);
    }
}
