package ai.prahari.admin;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

import ai.prahari.admin.auth.AdminPrincipal;
import ai.prahari.common.Ids;

/** Append-only record of administrative changes (who changed what, when). */
@Service
public class AuditService {

    public record AuditEvent(UUID id, UUID actorUserId, String action, String targetType, String targetId,
                             String details, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public AuditService(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void record(AdminPrincipal actor, String action, String targetType, Object targetId, Map<String, ?> details) {
        jdbc.sql("""
                INSERT INTO audit_events (id, tenant_id, actor_user_id, action, target_type, target_id, details)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)""")
                .params(Ids.newId(), actor.tenantId(), actor.userId(), action, targetType,
                        targetId == null ? null : targetId.toString(), mapper.writeValueAsString(details))
                .update();
    }

    public List<AuditEvent> recent(UUID tenantId, int limit) {
        return jdbc.sql("""
                SELECT id, actor_user_id, action, target_type, target_id, details::text, created_at
                FROM audit_events WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?""")
                .params(tenantId, limit)
                .query((rs, i) -> new AuditEvent(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getObject(7, OffsetDateTime.class).toInstant()))
                .list();
    }
}
