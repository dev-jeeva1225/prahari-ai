package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import ai.prahari.observability.MaintenanceJobs;

class MaintenanceJobsIntegrationTest extends IntegrationTestBase {

    @Autowired
    MaintenanceJobs maintenance;

    @Test
    void purgesAuditEventsPastTheirRetention() {
        UUID old = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        insertAudit(old, OffsetDateTime.now().minusDays(400));
        insertAudit(recent, OffsetDateTime.now().minusDays(1));

        maintenance.cleanUp();

        assertThat(auditExists(old)).isFalse();
        assertThat(auditExists(recent)).isTrue();
    }

    private void insertAudit(UUID id, OffsetDateTime at) {
        jdbc.sql("INSERT INTO audit_events (id, tenant_id, action, target_type, created_at) VALUES (?, ?, 'test.event', 'test', ?)")
                .params(id, tenantId(), at).update();
    }

    private boolean auditExists(UUID id) {
        return jdbc.sql("SELECT count(*) FROM audit_events WHERE id = ?").param(id).query(Integer.class).single() > 0;
    }
}
