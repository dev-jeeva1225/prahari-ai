package ai.prahari.tenancy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ApiKeyRepository {

    public record ApiKeyRow(UUID id, UUID tenantId, UUID policyId, String name, String prefix, String keyHash,
                            String status, Instant lastUsedAt, Instant expiresAt, Instant createdAt) {

        public boolean usable(Instant now) {
            return "ACTIVE".equals(status) && (expiresAt == null || expiresAt.isAfter(now));
        }
    }

    private static final String COLUMNS =
            "id, tenant_id, policy_id, name, prefix, key_hash, status, last_used_at, expires_at, created_at";

    private final JdbcClient jdbc;

    public ApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ApiKeyRow> findByPrefix(String prefix) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM api_keys WHERE prefix = ?")
                .param(prefix)
                .query(ApiKeyRepository::map)
                .optional();
    }

    public Optional<ApiKeyRow> findById(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM api_keys WHERE tenant_id = ? AND id = ?")
                .params(tenantId, id)
                .query(ApiKeyRepository::map)
                .optional();
    }

    public List<ApiKeyRow> findAll(UUID tenantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM api_keys WHERE tenant_id = ? ORDER BY created_at DESC")
                .param(tenantId)
                .query(ApiKeyRepository::map)
                .list();
    }

    public void insert(UUID id, UUID tenantId, UUID policyId, String name, String prefix, String keyHash) {
        jdbc.sql("INSERT INTO api_keys (id, tenant_id, policy_id, name, prefix, key_hash) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, tenantId, policyId, name, prefix, keyHash)
                .update();
    }

    public boolean revoke(UUID tenantId, UUID id) {
        return jdbc.sql("UPDATE api_keys SET status = 'REVOKED', updated_at = now() WHERE tenant_id = ? AND id = ? AND status = 'ACTIVE'")
                .params(tenantId, id)
                .update() == 1;
    }

    public boolean updatePolicy(UUID tenantId, UUID id, UUID policyId) {
        return jdbc.sql("UPDATE api_keys SET policy_id = ?, updated_at = now() WHERE tenant_id = ? AND id = ?")
                .params(policyId, tenantId, id)
                .update() == 1;
    }

    public void touchLastUsed(UUID id) {
        jdbc.sql("UPDATE api_keys SET last_used_at = now() WHERE id = ? AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')")
                .param(id)
                .update();
    }

    private static ApiKeyRow map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new ApiKeyRow(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("policy_id", UUID.class),
                rs.getString("name"),
                rs.getString("prefix"),
                rs.getString("key_hash"),
                rs.getString("status"),
                toInstant(rs.getObject("last_used_at", OffsetDateTime.class)),
                toInstant(rs.getObject("expires_at", OffsetDateTime.class)),
                toInstant(rs.getObject("created_at", OffsetDateTime.class)));
    }

    private static Instant toInstant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
