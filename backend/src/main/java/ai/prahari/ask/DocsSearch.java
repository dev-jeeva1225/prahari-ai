package ai.prahari.ask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ai.prahari.embedding.EmbeddingProvider;

/**
 * Hybrid search over the documentation: BM25 keywords and MiniLM meaning, fused by reciprocal
 * rank. Keywords find exact terms (`x-prahari-cache`, `insufficient_quota`); vectors find
 * paraphrases ("how long do cached answers stay valid" for a section about TTLs). Reciprocal
 * rank fusion needs no score calibration between the two: a chunk earns {@code 1 / (K + rank)}
 * from each list it appears in. Measured per method in {@code evals/results/ask-eval.md}.
 */
public final class DocsSearch {

    public enum Mode { KEYWORD, MEANING, HYBRID }

    /**
     * Below this best cosine similarity the question is treated as not about Prahari. Chosen on the
     * dev set for all-MiniLM-L6-v2 ({@link #CALIBRATED_MODEL}); see {@code evals/results/ask-eval.md}.
     * Other embedding models (the hashing fallback) are not judged: every question counts as on topic.
     */
    public static final double MIN_SIMILARITY = 0.25;
    static final String CALIBRATED_MODEL = "local-minilm";

    /** Candidates taken from each ranking before fusion. */
    static final int CANDIDATES = 50;
    /**
     * The usual RRF constant, unweighted: on the dev set, weighting either ranking or changing K
     * moved results by one or two questions either way, which is noise at this size.
     */
    static final int RRF_K = 60;

    /**
     * @param keywordRank 1-based BM25 rank, or null when BM25 did not find the chunk
     * @param meaningRank 1-based vector rank, or null
     * @param similarity  cosine similarity to the question, or null without a vector
     */
    public record Hit(DocChunk chunk, double score, Integer keywordRank, Integer meaningRank, Double similarity) {
    }

    /**
     * @param bestSimilarity highest cosine similarity of any chunk, or null when vectors were not used;
     *                       a low value means the question is probably not about Prahari
     * @param vectorsUsed    false while the index is still embedding, or when the embedder is busy
     * @param onTopic        false only when the calibrated model finds no section close to the question
     */
    public record Result(List<Hit> hits, Double bestSimilarity, boolean vectorsUsed, boolean onTopic) {
    }

    private final DocsCorpus corpus;
    private final LexicalIndex lexical;
    private final VectorIndex vectors;
    private final EmbeddingProvider embeddings;

    DocsSearch(DocsCorpus corpus, LexicalIndex lexical, VectorIndex vectors, EmbeddingProvider embeddings) {
        this.corpus = corpus;
        this.lexical = lexical;
        this.vectors = vectors;
        this.embeddings = embeddings;
    }

    /** Builds a search with every chunk embedded up front: for tests and the offline eval. */
    public static DocsSearch embedAll(DocsCorpus corpus, EmbeddingProvider embeddings) {
        VectorIndex vectors = new VectorIndex(corpus.size());
        for (int i = 0; i < corpus.size(); i++) {
            vectors.set(i, embeddings.embed(corpus.get(i).embeddingText()));
        }
        return new DocsSearch(corpus, new LexicalIndex(corpus.chunks()), vectors, embeddings);
    }

    /**
     * @param onePerSection keep only the best chunk of each section, so a list of links does not
     *                      repeat itself; answer mode keeps neighbours from the same section
     */
    public Result search(String question, int limit, Mode mode, boolean onePerSection) {
        List<Ranked> keyword = mode == Mode.MEANING ? List.of() : lexical.search(question, CANDIDATES);
        List<Ranked> meaning = List.of();
        boolean vectorsUsed = false;
        boolean judgeable = vectors.complete(); // read before the search, which may see fewer chunks
        if (mode != Mode.KEYWORD && vectors.filled() > 0) {
            try {
                meaning = vectors.search(embeddings.embed(question), CANDIDATES);
                vectorsUsed = true;
            } catch (RuntimeException e) {
                // Embedder overloaded or timed out: keywords alone still give an answer.
            }
        }
        Double best = meaning.isEmpty() ? null : meaning.getFirst().score();

        Map<Integer, Integer> keywordRanks = ranks(keyword);
        Map<Integer, Integer> meaningRanks = ranks(meaning);
        Map<Integer, Double> similarity = new HashMap<>();
        meaning.forEach(r -> similarity.put(r.ordinal(), r.score()));

        Map<Integer, Double> fused = new HashMap<>();
        keywordRanks.forEach((ordinal, rank) -> fused.merge(ordinal, 1.0 / (RRF_K + rank), Double::sum));
        meaningRanks.forEach((ordinal, rank) -> fused.merge(ordinal, 1.0 / (RRF_K + rank), Double::sum));

        List<Map.Entry<Integer, Double>> order = new ArrayList<>(fused.entrySet());
        // Ties (possible when only one ranking contributes) keep document order, so results are stable.
        order.sort(Map.Entry.<Integer, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));

        List<Hit> hits = new ArrayList<>();
        Set<String> sections = new HashSet<>();
        for (Map.Entry<Integer, Double> e : order) {
            DocChunk chunk = corpus.get(e.getKey());
            if (onePerSection && !sections.add(chunk.path() + "#" + chunk.anchor())) {
                continue;
            }
            hits.add(new Hit(chunk, e.getValue(), keywordRanks.get(e.getKey()), meaningRanks.get(e.getKey()),
                    similarity.get(e.getKey())));
            if (hits.size() == limit) {
                break;
            }
        }
        boolean onTopic = best == null || !judgeable || !CALIBRATED_MODEL.equals(embeddings.name()) || best >= MIN_SIMILARITY;
        return new Result(List.copyOf(hits), best, vectorsUsed, onTopic);
    }

    private static Map<Integer, Integer> ranks(List<Ranked> ranking) {
        Map<Integer, Integer> out = new HashMap<>();
        List<Ranked> sorted = new ArrayList<>(ranking);
        sorted.sort(Comparator.comparingDouble(Ranked::score).reversed());
        for (int i = 0; i < sorted.size(); i++) {
            out.putIfAbsent(sorted.get(i).ordinal(), i + 1);
        }
        return out;
    }
}
