package ai.prahari.ask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Chunk embeddings in memory, searched exhaustively. About 650 unit vectors of 384 floats is
 * 1 MB and a full scan takes well under a millisecond, so an approximate index would only
 * add recall loss. Vectors arrive in the background after start-up; until a chunk has one it
 * is simply not a vector candidate.
 */
final class VectorIndex {

    private final AtomicReferenceArray<float[]> vectors;
    private final AtomicInteger filled = new AtomicInteger();
    private volatile boolean finished;

    VectorIndex(int size) {
        this.vectors = new AtomicReferenceArray<>(size);
    }

    void set(int ordinal, float[] unitVector) {
        if (vectors.getAndSet(ordinal, unitVector) == null) {
            filled.incrementAndGet();
        }
    }

    boolean has(int ordinal) {
        return vectors.get(ordinal) != null;
    }

    /** Called when indexing has ended, even if some chunks could not be embedded. */
    void finish() {
        finished = true;
    }

    /** False while chunks may still be missing: a low best score then says nothing about the question. */
    boolean complete() {
        return finished || filled.get() == vectors.length();
    }

    int filled() {
        return filled.get();
    }

    /** Cosine similarity, best first. Both sides are unit length, so it is the dot product. */
    List<Ranked> search(float[] query, int limit) {
        List<Ranked> all = new ArrayList<>(vectors.length());
        for (int i = 0; i < vectors.length(); i++) {
            float[] v = vectors.get(i);
            if (v != null) {
                all.add(new Ranked(i, dot(query, v)));
            }
        }
        all.sort(Comparator.comparingDouble(Ranked::score).reversed());
        return all.size() > limit ? List.copyOf(all.subList(0, limit)) : all;
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }
}
