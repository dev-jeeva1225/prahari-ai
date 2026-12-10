package ai.prahari.embedding;

/** Turns text into a unit-length vector for semantic cache lookups. */
public interface EmbeddingProvider {

    /** Dimensions must match the {@code cache_entries.embedding} column (384). */
    int DIMENSIONS = 384;

    String name();

    float[] embed(String text);
}
