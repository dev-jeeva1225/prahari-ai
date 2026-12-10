package ai.prahari.cache;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

/**
 * Cache storage on PostgreSQL + pgvector. Vectors are passed as text literals and cast with
 * {@code ::vector}, which avoids a driver extension.
 */
@Repository
public class CacheRepository {

    private static final Logger log = LoggerFactory.getLogger(CacheRepository.class);

    public record Entry(UUID id, String entityFingerprint, String promptRedacted, CachedCompletion completion,
                        double similarity) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    /** Null until checked: whether pgvector supports iterative HNSW scans (0.8.0+). */
    private volatile Boolean iterativeScan;

    public CacheRepository(JdbcClient jdbc, ObjectMapper mapper, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setReadOnly(true);
    }

    public Optional<Entry> findExact(UUID tenantId, String exactHash, Instant now) {
        return jdbc.sql("""
                SELECT id, entity_fingerprint, prompt_redacted, response_redacted::text AS response
                FROM cache_entries
                WHERE tenant_id = ? AND exact_hash = ? AND expires_at > ?
                ORDER BY created_at DESC LIMIT 1""")
                .params(tenantId, exactHash, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .query((rs, i) -> new Entry(rs.getObject("id", UUID.class), rs.getString("entity_fingerprint"),
                        rs.getString("prompt_redacted"), read(rs.getString("response")), 1.0))
                .optional();
    }

    /**
     * Nearest entries in the same scope, embedded by the same model, by cosine similarity, best first.
     *
     * <p>When the planner uses the HNSW index, pgvector applies the WHERE filters after it has picked
     * the index's nearest rows, so a small tenant or scope could get no candidates at all. With
     * pgvector 0.8+ an iterative scan keeps searching until enough rows pass the filters; the
     * materialized CTE then puts the relaxed order back into exact distance order.
     */
    public List<Entry> findNearest(UUID tenantId, String scopeHash, String embeddingModel, float[] embedding,
                                   Instant now, int limit) {
        String vector = toVectorLiteral(embedding);
        return tx.execute(status -> {
            if (supportsIterativeScan()) {
                jdbc.sql("SELECT set_config('hnsw.iterative_scan', 'relaxed_order', true)").query().singleValue();
            }
            return jdbc.sql("""
                    WITH nearest AS MATERIALIZED (
                        SELECT id, entity_fingerprint, prompt_redacted, response_redacted::text AS response,
                               embedding <=> ?::vector AS distance
                        FROM cache_entries
                        WHERE tenant_id = ? AND scope_hash = ? AND embedding_model = ? AND expires_at > ?
                          AND embedding IS NOT NULL
                        ORDER BY distance
                        LIMIT ?)
                    SELECT id, entity_fingerprint, prompt_redacted, response, 1 - distance AS similarity
                    FROM nearest
                    ORDER BY distance""")
                    .params(vector, tenantId, scopeHash, embeddingModel, OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                            limit)
                    .query((rs, i) -> new Entry(rs.getObject("id", UUID.class), rs.getString("entity_fingerprint"),
                            rs.getString("prompt_redacted"), read(rs.getString("response")), rs.getDouble("similarity")))
                    .list();
        });
    }

    private boolean supportsIterativeScan() {
        Boolean known = iterativeScan;
        if (known == null) {
            String version = jdbc.sql("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
                    .query(String.class).optional().orElse("0");
            known = atLeast(version, 0, 8);
            iterativeScan = known;
            log.info("pgvector {}: iterative HNSW scans {}", version, known ? "on" : "not available");
        }
        return known;
    }

    static boolean atLeast(String version, int major, int minor) {
        String[] parts = version.split("\\.");
        try {
            int ma = Integer.parseInt(parts[0]);
            int mi = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return ma > major || (ma == major && mi >= minor);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Stores an entry. Identical requests that miss at the same time both try to store; the first
     * wins and the second is dropped, unless the existing row has already expired, which is replaced.
     */
    public void insert(UUID id, UUID tenantId, UUID apiKeyId, String scopeHash, String exactHash, float[] embedding,
                       String embeddingModel, String fingerprint, String promptRedacted, CachedCompletion completion,
                       String modelAlias, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO cache_entries (id, tenant_id, api_key_id, scope_hash, exact_hash, embedding,
                    embedding_model, entity_fingerprint, prompt_redacted, response_redacted, model_alias, expires_at)
                VALUES (?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (tenant_id, exact_hash) DO UPDATE SET
                    api_key_id = EXCLUDED.api_key_id, scope_hash = EXCLUDED.scope_hash,
                    embedding = EXCLUDED.embedding, embedding_model = EXCLUDED.embedding_model,
                    entity_fingerprint = EXCLUDED.entity_fingerprint, prompt_redacted = EXCLUDED.prompt_redacted,
                    response_redacted = EXCLUDED.response_redacted, model_alias = EXCLUDED.model_alias,
                    expires_at = EXCLUDED.expires_at, hit_count = 0, created_at = now()
                WHERE cache_entries.expires_at <= now()""")
                .params(id, tenantId, apiKeyId, scopeHash, exactHash,
                        embedding == null ? null : toVectorLiteral(embedding), embeddingModel, fingerprint,
                        promptRedacted, mapper.writeValueAsString(completion), modelAlias,
                        OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC))
                .update();
    }

    public void recordHit(UUID id) {
        jdbc.sql("UPDATE cache_entries SET hit_count = hit_count + 1 WHERE id = ?").param(id).update();
    }

    public int purge(UUID tenantId, UUID apiKeyId) {
        if (apiKeyId == null) {
            return jdbc.sql("DELETE FROM cache_entries WHERE tenant_id = ?").param(tenantId).update();
        }
        return jdbc.sql("DELETE FROM cache_entries WHERE tenant_id = ? AND api_key_id = ?")
                .params(tenantId, apiKeyId).update();
    }

    public int deleteExpired(Instant now) {
        return jdbc.sql("DELETE FROM cache_entries WHERE expires_at <= ?")
                .param(OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).update();
    }

    private CachedCompletion read(String json) {
        return mapper.readValue(json, CachedCompletion.class);
    }

    static String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }
}
