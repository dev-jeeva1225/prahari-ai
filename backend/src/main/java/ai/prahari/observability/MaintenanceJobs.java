package ai.prahari.observability;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import ai.prahari.cache.CacheRepository;
import ai.prahari.common.PrahariProperties;
import ai.prahari.tenancy.TenantBootstrap;

/**
 * Housekeeping that keeps the database small (Neon's free tier has 1 GB) and the public demo
 * healthy: expired cache entries, old request logs (all tenants, plus a shorter window for the demo), idle rate-limit buckets, and demo budget resets.
 */
@Component
public class MaintenanceJobs {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final JdbcClient jdbc;
    private final CacheRepository cache;
    private final TenantBootstrap bootstrap;
    private final PrahariProperties props;
    private final Clock clock;
    /** Request logs of every tenant are kept this long; the public demo keeps fewer (prahari.demo.retention-days). */
    private final int logRetentionDays;
    /** Admin audit events (policy and key changes) are kept longer than request logs, but not forever. */
    private final int auditRetentionDays;

    public MaintenanceJobs(JdbcClient jdbc, CacheRepository cache, TenantBootstrap bootstrap, PrahariProperties props,
                           Clock clock,
                           @Value("${prahari.request-log-retention-days:${PRAHARI_REQUEST_LOG_RETENTION_DAYS:30}}")
                           int logRetentionDays,
                           @Value("${prahari.audit-retention-days:${PRAHARI_AUDIT_RETENTION_DAYS:180}}")
                           int auditRetentionDays) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.bootstrap = bootstrap;
        this.props = props;
        this.clock = clock;
        this.logRetentionDays = logRetentionDays;
        this.auditRetentionDays = auditRetentionDays;
    }

    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT2M")
    public void cleanUp() {
        OffsetDateTime now = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC));
        int cacheRows = cache.deleteExpired(now.toInstant());
        int buckets = jdbc.sql("DELETE FROM rate_limit_buckets WHERE updated_at < ?").param(now.minusDays(1)).update();
        int logs = jdbc.sql("DELETE FROM request_logs WHERE created_at < ?")
                .param(now.minusDays(logRetentionDays)).update();
        if (bootstrap.demo() != null) {
            logs += jdbc.sql("DELETE FROM request_logs WHERE tenant_id = ? AND created_at < ?")
                    .params(bootstrap.demo().tenantId(), now.minusDays(props.demo().retentionDays())).update();
        }
        int audits = jdbc.sql("DELETE FROM audit_events WHERE created_at < ?")
                .param(now.minusDays(auditRetentionDays)).update();
        if (cacheRows + buckets + logs + audits > 0) {
            log.info("Maintenance removed {} cache entries, {} rate-limit buckets, {} request logs, {} audit events",
                    cacheRows, buckets, logs, audits);
        }
    }

    /** The public demo key's spend is reset hourly so visitors can never exhaust it for everyone. */
    @Scheduled(cron = "0 0 * * * *")
    public void resetDemoBudget() {
        if (bootstrap.demo() == null) {
            return;
        }
        // Looked up each time, because an admin may have rotated the key since start-up.
        bootstrap.builtInKeyId(TenantBootstrap.DEMO_KEY_NAME).ifPresent(keyId ->
                jdbc.sql("UPDATE budget_periods SET spent_inr = 0, updated_at = now() WHERE api_key_id = ?")
                        .param(keyId).update());
    }
}
