package ai.prahari.embedding;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * A deterministic, dependency-free embedding based on feature hashing of words and word pairs.
 * It captures lexical overlap, not meaning, so it is used for tests and as a lightweight
 * fallback; the local ONNX model is the default in real deployments.
 */
public class HashingEmbeddingProvider implements EmbeddingProvider {

    @Override
    public String name() {
        return "hashing";
    }

    @Override
    public float[] embed(String text) {
        float[] v = new float[DIMENSIONS];
        String[] words = text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}\\[\\]_₹]+");
        String previous = null;
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            add(v, w, 1.0f);
            if (previous != null) {
                add(v, previous + " " + w, 0.5f);
            }
            previous = w;
        }
        normalize(v);
        return v;
    }

    private static void add(float[] v, String feature, float weight) {
        CRC32 crc = new CRC32();
        crc.update(feature.getBytes(StandardCharsets.UTF_8));
        long h = crc.getValue();
        int index = (int) (h % DIMENSIONS);
        float sign = ((h >> 20) & 1) == 0 ? 1f : -1f;
        v[index] += sign * weight;
    }

    static void normalize(float[] v) {
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < v.length; i++) {
                v[i] /= (float) norm;
            }
        }
    }
}
