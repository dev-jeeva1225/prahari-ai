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

    @Test
    void doesNotResetTheSpendOfAnotherKeyWithTheSameName() {
        UUID policyId = policies.findAll(tenantId()).getFirst().id();
        var copy = apiKeys.issue(tenantId(), policyId, ai.prahari.tenancy.TenantBootstrap.DEMO_KEY_NAME);
        try {
            insertSpend(copy.id());
            maintenance.resetDemoBudget();
            assertThat(spend(copy.id())).isEqualByComparingTo("7");
        } finally {
            apiKeys.revoke(tenantId(), copy.id());
        }
    }

    @Test
    void resetsTheSpendOfARotatedDemoKey() {
        UUID original = bootstrap.demo().keyId();
        UUID policyId = jdbc.sql("SELECT policy_id FROM api_keys WHERE id = ?").param(original).query(UUID.class).single();
        var replacement = apiKeys.issue(tenantId(), policyId, ai.prahari.tenancy.TenantBootstrap.DEMO_KEY_NAME);
        apiKeys.revoke(tenantId(), original);
        try {
            insertSpend(replacement.id());
            maintenance.resetDemoBudget();
            assertThat(spend(replacement.id())).isZero();
        } finally {
            jdbc.sql("UPDATE api_keys SET status = 'ACTIVE' WHERE id = ?").param(original).update();
            apiKeys.revoke(tenantId(), replacement.id());
        }
    }

    private void insertSpend(UUID keyId) {
        jdbc.sql("""
                INSERT INTO budget_periods (id, tenant_id, api_key_id, period_type, period_start, limit_inr, spent_inr)
                VALUES (?, ?, ?, 'DAY', DATE '2026-01-01', 50, 7)""").params(UUID.randomUUID(), tenantId(), keyId).update();
    }

    private java.math.BigDecimal spend(UUID keyId) {
        return jdbc.sql("SELECT sum(spent_inr) FROM budget_periods WHERE api_key_id = ?").param(keyId)
                .query(java.math.BigDecimal.class).single();
    }

    private void insertAudit(UUID id, OffsetDateTime at) {
        jdbc.sql("INSERT INTO audit_events (id, tenant_id, action, target_type, created_at) VALUES (?, ?, 'test.event', 'test', ?)")
                .params(id, tenantId(), at).update();
    }

    private boolean auditExists(UUID id) {
        return jdbc.sql("SELECT count(*) FROM audit_events WHERE id = ?").param(id).query(Integer.class).single() > 0;
    }
}
