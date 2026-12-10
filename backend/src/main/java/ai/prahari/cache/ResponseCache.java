package ai.prahari.cache;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import ai.prahari.common.Ids;
import ai.prahari.embedding.EmbeddingProvider;
import ai.prahari.tenancy.Policy;

/**
 * Two-level response cache: exact match first (a hash lookup), then semantic match
 * (embedding + pgvector + entity guard). Only redacted text is ever stored.
 */
@Service
public class ResponseCache {

    public enum Outcome {
        /** Identical request seen before. */
        EXACT,
        /** Similar request with identical entities. */
        SEMANTIC,
        /** No entry close enough. */
        MISS,
        /** A similar entry existed but its entities differed, so it was refused. */
        GUARD_BLOCKED,
        /** Caching does not apply to this request. */
        BYPASS
    }

    /**
     * @param similarity        similarity of the served entry, or of the best candidate on a miss/block
     * @param embedding         the computed embedding, reused when storing the response after a miss
     * @param blockedPrompt     on GUARD_BLOCKED, the (redacted) prompt of the refused entry, for the demo trace
     */
    public record Lookup(Outcome outcome, CachedCompletion completion, Double similarity, float[] embedding,
                         String fingerprint, String blockedPrompt, String matchedPrompt) {

        public boolean hit() {
            return outcome == Outcome.EXACT || outcome == Outcome.SEMANTIC;
        }
    }

    private static final int CANDIDATES = 5;

    private final CacheRepository repository;
    private final EmbeddingProvider embeddings;
    private final Clock clock;

    public ResponseCache(CacheRepository repository, EmbeddingProvider embeddings, Clock clock) {
        this.repository = repository;
        this.embeddings = embeddings;
        this.clock = clock;
    }

    public Lookup lookup(UUID tenantId, Policy policy, CacheKeys.Keys keys) {
        Instant now = clock.instant();
        String fingerprint = EntityFingerprint.of(keys.finalUserMessage());

        var exact = repository.findExact(tenantId, keys.exactHash(), now);
        if (exact.isPresent()) {
            repository.recordHit(exact.get().id());
            return new Lookup(Outcome.EXACT, exact.get().completion(), 1.0, null, fingerprint, null,
                    exact.get().promptRedacted());
        }
        if (!policy.semanticCacheEnabled()) {
            return new Lookup(Outcome.MISS, null, null, null, fingerprint, null, null);
        }

        float[] vector = embeddings.embed(keys.finalUserMessage());
        List<CacheRepository.Entry> candidates =
                repository.findNearest(tenantId, keys.scopeHash(), vector, now, CANDIDATES);
        CacheRepository.Entry blocked = null;
        for (CacheRepository.Entry c : candidates) {
            if (c.similarity() < policy.similarityThreshold()) {
                break; // sorted best first
            }
            if (c.entityFingerprint().equals(fingerprint)) {
                repository.recordHit(c.id());
                return new Lookup(Outcome.SEMANTIC, c.completion(), c.similarity(), vector, fingerprint, null,
                        c.promptRedacted());
            }
            if (blocked == null) {
                blocked = c;
            }
        }
        if (blocked != null) {
            return new Lookup(Outcome.GUARD_BLOCKED, null, blocked.similarity(), vector, fingerprint,
                    blocked.promptRedacted(), null);
        }
        Double best = candidates.isEmpty() ? null : candidates.getFirst().similarity();
        return new Lookup(Outcome.MISS, null, best, vector, fingerprint, null, null);
    }

    public void store(UUID tenantId, UUID apiKeyId, Policy policy, String modelAlias, CacheKeys.Keys keys,
                      Lookup lookup, CachedCompletion completion) {
        float[] vector = lookup.embedding();
        if (vector == null && policy.semanticCacheEnabled()) {
            vector = embeddings.embed(keys.finalUserMessage());
        }
        repository.insert(Ids.newId(), tenantId, apiKeyId, keys.scopeHash(), keys.exactHash(), vector,
                lookup.fingerprint(), keys.finalUserMessage(), completion, modelAlias,
                clock.instant().plusSeconds(policy.cacheTtlSeconds()));
    }

    public int purge(UUID tenantId, UUID apiKeyId) {
        return repository.purge(tenantId, apiKeyId);
    }
}
