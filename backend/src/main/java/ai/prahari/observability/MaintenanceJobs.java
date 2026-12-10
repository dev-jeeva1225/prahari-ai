package ai.prahari.observability;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import ai.prahari.cache.CacheRepository;
import ai.prahari.common.PrahariProperties;
import ai.prahari.tenancy.TenantBootstrap;

/**
 * Housekeeping that keeps the database small (Neon's free tier has 1 GB) and the public demo
 * healthy: expired cache entries, old request logs, idle rate-limit buckets, and demo budget resets.
 */
@Component
public class MaintenanceJobs {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final JdbcClient jdbc;
    private final CacheRepository cache;
    private final TenantBootstrap bootstrap;
    private final PrahariProperties props;
    private final Clock clock;

    public MaintenanceJobs(JdbcClient jdbc, CacheRepository cache, TenantBootstrap bootstrap, PrahariProperties props,
                           Clock clock) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.bootstrap = bootstrap;
        this.props = props;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT2M")
    public void cleanUp() {
        OffsetDateTime now = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC));
        int cacheRows = cache.deleteExpired(now.toInstant());
        int buckets = jdbc.sql("DELETE FROM rate_limit_buckets WHERE updated_at < ?").param(now.minusDays(1)).update();
        int logs = 0;
        if (bootstrap.demo() != null) {
            logs = jdbc.sql("DELETE FROM request_logs WHERE tenant_id = ? AND created_at < ?")
                    .params(bootstrap.demo().tenantId(), now.minusDays(props.demo().retentionDays())).update();
        }
        if (cacheRows + buckets + logs > 0) {
            log.info("Maintenance removed {} cache entries, {} rate-limit buckets, {} demo request logs",
                    cacheRows, buckets, logs);
        }
    }

    /** The public demo key's spend is reset hourly so visitors can never exhaust it for everyone. */
    @Scheduled(cron = "0 0 * * * *")
    public void resetDemoBudget() {
        if (bootstrap.demo() == null) {
            return;
        }
        jdbc.sql("UPDATE budget_periods SET spent_inr = 0, updated_at = now() WHERE api_key_id = ?")
                .param(bootstrap.demo().keyId()).update();
    }
}
