package ai.prahari.cache;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.ObjectMapper;

/**
 * Cache storage on PostgreSQL + pgvector. Vectors are passed as text literals and cast with
 * {@code ::vector}, which avoids a driver extension.
 */
@Repository
public class CacheRepository {

    public record Entry(UUID id, String entityFingerprint, String promptRedacted, CachedCompletion completion,
                        double similarity) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public CacheRepository(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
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

    /** Nearest entries in the same scope by cosine similarity, best first. */
    public List<Entry> findNearest(UUID tenantId, String scopeHash, float[] embedding, Instant now, int limit) {
        String vector = toVectorLiteral(embedding);
        return jdbc.sql("""
                SELECT id, entity_fingerprint, prompt_redacted, response_redacted::text AS response,
                       1 - (embedding <=> ?::vector) AS similarity
                FROM cache_entries
                WHERE tenant_id = ? AND scope_hash = ? AND expires_at > ? AND embedding IS NOT NULL
                ORDER BY embedding <=> ?::vector
                LIMIT ?""")
                .params(vector, tenantId, scopeHash, OffsetDateTime.ofInstant(now, ZoneOffset.UTC), vector, limit)
                .query((rs, i) -> new Entry(rs.getObject("id", UUID.class), rs.getString("entity_fingerprint"),
                        rs.getString("prompt_redacted"), read(rs.getString("response")), rs.getDouble("similarity")))
                .list();
    }

    public void insert(UUID id, UUID tenantId, UUID apiKeyId, String scopeHash, String exactHash, float[] embedding,
                       String fingerprint, String promptRedacted, CachedCompletion completion, String modelAlias,
                       Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO cache_entries (id, tenant_id, api_key_id, scope_hash, exact_hash, embedding,
                    entity_fingerprint, prompt_redacted, response_redacted, model_alias, expires_at)
                VALUES (?, ?, ?, ?, ?, ?::vector, ?, ?, ?::jsonb, ?, ?)""")
                .params(id, tenantId, apiKeyId, scopeHash, exactHash,
                        embedding == null ? null : toVectorLiteral(embedding), fingerprint, promptRedacted,
                        mapper.writeValueAsString(completion), modelAlias,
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
