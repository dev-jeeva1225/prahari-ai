package ai.prahari.embedding;

/** Turns text into a unit-length vector for semantic cache lookups. */
public interface EmbeddingProvider {

    /** Dimensions must match the {@code cache_entries.embedding} column (384). */
    int DIMENSIONS = 384;

    /** Stored with each cache entry; vectors from different models are never compared. */
    String name();

    float[] embed(String text);

    /**
     * True when the model would cut {@code text} short. Two long prompts that differ only after
     * the cut-off would embed identically, so the cache uses exact matching only for them.
     */
    default boolean truncates(String text) {
        return false;
    }
}
