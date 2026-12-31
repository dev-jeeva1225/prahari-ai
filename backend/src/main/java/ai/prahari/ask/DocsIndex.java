package ai.prahari.ask;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import ai.prahari.embedding.EmbeddingProvider;

/**
 * Owns the documentation search. Keyword search works as soon as the bean exists; vectors are
 * filled in by one background virtual thread after start-up, from the database when this text
 * was embedded before, otherwise by the embedding model (and then stored). On a 0.1-CPU host a
 * full re-embed takes minutes, so a restart costs only a database read, and a docs change
 * re-embeds only the chunks it touched.
 */
@Component
@ConditionalOnProperty(name = "prahari.ask.enabled", havingValue = "true")
public class DocsIndex {

    private static final Logger log = LoggerFactory.getLogger(DocsIndex.class);
    private static final int ATTEMPTS = 3;

    public record Status(int chunks, int embedded) {
        public boolean complete() {
            return embedded == chunks;
        }
    }

    private final DocsCorpus corpus;
    private final VectorIndex vectors;
    private final DocsSearch search;
    private final EmbeddingProvider embeddings;
    private final DocEmbeddingRepository repository;
    private volatile Thread worker;
    private volatile boolean stopping;

    DocsIndex(EmbeddingProvider embeddings, DocEmbeddingRepository repository) {
        long start = System.nanoTime();
        this.corpus = DocsCorpus.fromClasspath();
        this.vectors = new VectorIndex(corpus.size());
        this.search = new DocsSearch(corpus, new LexicalIndex(corpus.chunks()), vectors, embeddings);
        log.info("Ask Prahari: keyword index of {} documentation chunks built in {} ms", corpus.size(),
                (System.nanoTime() - start) / 1_000_000);
        this.embeddings = embeddings;
        this.repository = repository;
    }

    public DocsSearch search() {
        return search;
    }

    public Status status() {
        return new Status(corpus.size(), vectors.filled());
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        worker = Thread.ofVirtual().name("docs-embedder").start(this::embedAll);
    }

    @PreDestroy
    void stop() {
        stopping = true;
        Thread t = worker;
        if (t != null) {
            t.interrupt();
        }
    }

    void embedAll() {
        long start = System.nanoTime();
        String model = embeddings.name();
        Map<String, float[]> stored;
        try {
            stored = repository.load(model);
        } catch (RuntimeException e) {
            log.warn("Ask Prahari: could not read stored embeddings ({}); embedding every chunk", e.getClass().getSimpleName());
            stored = Map.of();
        }
        // Stored vectors first, so one changed chunk does not keep the ones after it waiting.
        for (int i = 0; i < corpus.size(); i++) {
            float[] vector = stored.get(sha256(corpus.get(i).embeddingText()));
            if (vector != null) {
                vectors.set(i, vector);
            }
        }
        Set<String> used = new HashSet<>();
        int computed = 0;
        for (int i = 0; i < corpus.size() && !stopping; i++) {
            String text = corpus.get(i).embeddingText();
            String hash = sha256(text);
            used.add(hash);
            float[] vector = stored.get(hash);
            if (vector == null) {
                vector = embed(text);
                if (vector == null) {
                    continue; // stays keyword-only until the next start
                }
                computed++;
                try {
                    repository.save(model, hash, vector);
                } catch (RuntimeException e) {
                    log.debug("Ask Prahari: could not store an embedding ({})", e.getClass().getSimpleName());
                }
            }
            vectors.set(i, vector);
        }
        if (stopping) {
            return;
        }
        vectors.finish();
        Set<String> unused = new HashSet<>(stored.keySet());
        unused.removeAll(used);
        try {
            repository.delete(model, unused);
        } catch (RuntimeException e) {
            log.debug("Ask Prahari: could not delete old embeddings ({})", e.getClass().getSimpleName());
        }
        log.info("Ask Prahari: {} of {} documentation chunks searchable by meaning ({} embedded now, {} old vectors removed) in {} ms",
                vectors.filled(), corpus.size(), computed, unused.size(), (System.nanoTime() - start) / 1_000_000);
    }

    /** The embedder fails fast when its queue is full (gateway traffic comes first), so retry gently. */
    private float[] embed(String text) {
        for (int attempt = 1; attempt <= ATTEMPTS && !stopping; attempt++) {
            try {
                return embeddings.embed(text);
            } catch (RuntimeException e) {
                try {
                    Thread.sleep(1_000L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
