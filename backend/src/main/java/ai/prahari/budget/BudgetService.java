package ai.prahari.budget;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;

import ai.prahari.common.GatewayException;
import ai.prahari.common.Ids;

/**
 * Per-key spend limits with reserve-then-settle accounting, like a card authorization hold.
 *
 * <ol>
 *   <li><b>Reserve</b> the estimated cost before calling the provider. One conditional UPDATE
 *       per period ({@code spent + reserved + amount <= limit}) means concurrent requests cannot
 *       overspend, without explicit locks.</li>
 *   <li><b>Settle</b> with the actual cost once usage is known; the hold is released.</li>
 *   <li>A sweeper releases holds left behind by crashed requests.</li>
 * </ol>
 * Periods are calendar days and months in IST.
 */
@Service
public class BudgetService {

    private static final Logger log = LoggerFactory.getLogger(BudgetService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Duration STALE_AFTER = Duration.ofMinutes(15);

    public record Limits(BigDecimal dailyInr, BigDecimal monthlyInr) {
        static final Limits NONE = new Limits(null, null);

        boolean unlimited() {
            return dailyInr == null && monthlyInr == null;
        }
    }

    /** A held amount; {@link #NONE} when the key has no budget. */
    public record Reservation(UUID id, List<UUID> periodIds, BigDecimal amount) {
        public static final Reservation NONE = new Reservation(null, List.of(), BigDecimal.ZERO);

        public boolean isNone() {
            return id == null;
        }
    }

    public record PeriodUsage(String periodType, LocalDate periodStart, BigDecimal limitInr, BigDecimal spentInr,
                              BigDecimal reservedInr) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    private final LoadingCache<UUID, Limits> limitsCache;

    public BudgetService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.limitsCache = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(Duration.ofSeconds(30))
                .build(this::loadLimits);
    }

    private Limits loadLimits(UUID apiKeyId) {
        return jdbc.sql("SELECT daily_limit_inr, monthly_limit_inr FROM budget_limits WHERE api_key_id = ?")
                .param(apiKeyId)
                .query((rs, i) -> new Limits(rs.getBigDecimal(1), rs.getBigDecimal(2)))
                .optional()
                .orElse(Limits.NONE);
    }

    public Limits limits(UUID apiKeyId) {
        return limitsCache.get(apiKeyId);
    }

    @Transactional
    public void setLimits(UUID tenantId, UUID apiKeyId, BigDecimal dailyInr, BigDecimal monthlyInr) {
        jdbc.sql("""
                INSERT INTO budget_limits (api_key_id, tenant_id, daily_limit_inr, monthly_limit_inr)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (api_key_id) DO UPDATE
                SET daily_limit_inr = EXCLUDED.daily_limit_inr, monthly_limit_inr = EXCLUDED.monthly_limit_inr,
                    updated_at = now()""")
                .params(apiKeyId, tenantId, dailyInr, monthlyInr)
                .update();
        // Apply the new limits to the current periods immediately.
        LocalDate today = LocalDate.now(clock.withZone(IST));
        updateCurrentLimit(apiKeyId, "DAY", today, dailyInr);
        updateCurrentLimit(apiKeyId, "MONTH", today.withDayOfMonth(1), monthlyInr);
        limitsCache.invalidate(apiKeyId);
    }

    private void updateCurrentLimit(UUID apiKeyId, String type, LocalDate start, BigDecimal limit) {
        // Removing a limit keeps the period row and its spend: deleting it would reset usage to
        // zero, so removing and re-adding a limit would hand out a fresh budget. A period whose
        // limit is removed is simply no longer checked or shown.
        if (limit != null) {
            jdbc.sql("UPDATE budget_periods SET limit_inr = ?, updated_at = now() WHERE api_key_id = ? AND period_type = ? AND period_start = ?")
                    .params(limit, apiKeyId, type, start).update();
        }
    }

    /**
     * Copies the current day's and month's spend from one key to another, so a rotated key keeps
     * the usage of the key it replaces instead of starting with a fresh budget.
     */
    @Transactional
    public void carryOverUsage(UUID tenantId, UUID fromKeyId, UUID toKeyId) {
        LocalDate today = LocalDate.now(clock.withZone(IST));
        record Period(String type, LocalDate start, BigDecimal limit, BigDecimal spent) {
        }
        List<Period> current = jdbc.sql("""
                SELECT period_type, period_start, limit_inr, spent_inr FROM budget_periods
                WHERE tenant_id = ? AND api_key_id = ?
                  AND ((period_type = 'DAY' AND period_start = ?) OR (period_type = 'MONTH' AND period_start = ?))""")
                .params(tenantId, fromKeyId, today, today.withDayOfMonth(1))
                .query((rs, i) -> new Period(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3),
                        rs.getBigDecimal(4)))
                .list();
        for (Period p : current) {
            jdbc.sql("""
                    INSERT INTO budget_periods (id, tenant_id, api_key_id, period_type, period_start, limit_inr, spent_inr)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (api_key_id, period_type, period_start) DO UPDATE
                    SET spent_inr = budget_periods.spent_inr + EXCLUDED.spent_inr, updated_at = now()""")
                    .params(Ids.newId(), tenantId, toKeyId, p.type(), p.start(), p.limit(), p.spent())
                    .update();
        }
    }

    /** Holds {@code amount} against every active period, or throws a 429 {@code insufficient_quota}. */
    @Transactional
    public Reservation reserve(UUID tenantId, UUID apiKeyId, BigDecimal amount) {
        Limits limits = limits(apiKeyId);
        if (limits.unlimited()) {
            return Reservation.NONE;
        }
        LocalDate today = LocalDate.now(clock.withZone(IST));
        List<UUID> periodIds = new ArrayList<>();
        if (limits.dailyInr() != null) {
            periodIds.add(holdOn(tenantId, apiKeyId, "DAY", today, limits.dailyInr(), amount, "daily"));
        }
        if (limits.monthlyInr() != null) {
            periodIds.add(holdOn(tenantId, apiKeyId, "MONTH", today.withDayOfMonth(1), limits.monthlyInr(), amount, "monthly"));
        }
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO budget_reservations (id, tenant_id, api_key_id, period_ids, amount_inr) VALUES (?, ?, ?, ?::uuid[], ?)")
                .params(id, tenantId, apiKeyId, uuidArray(periodIds), amount)
                .update();
        return new Reservation(id, List.copyOf(periodIds), amount);
    }

    private UUID holdOn(UUID tenantId, UUID apiKeyId, String type, LocalDate start, BigDecimal limit,
                        BigDecimal amount, String label) {
        jdbc.sql("""
                INSERT INTO budget_periods (id, tenant_id, api_key_id, period_type, period_start, limit_inr)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (api_key_id, period_type, period_start) DO NOTHING""")
                .params(Ids.newId(), tenantId, apiKeyId, type, start, limit)
                .update();
        Optional<UUID> held = jdbc.sql("""
                UPDATE budget_periods SET reserved_inr = reserved_inr + ?, updated_at = now()
                WHERE api_key_id = ? AND period_type = ? AND period_start = ?
                  AND spent_inr + reserved_inr + ? <= limit_inr
                RETURNING id""")
                .params(amount, apiKeyId, type, start, amount)
                .query(UUID.class)
                .optional();
        // Throwing inside the transaction rolls back any hold already taken on another period.
        return held.orElseThrow(() -> GatewayException.budgetExhausted(label));
    }

    /**
     * Replaces the hold with the actual cost. Actual cost may exceed the hold slightly; it is still
     * recorded. Call it at most once per reservation with a non-zero cost: a second call would
     * record the cost again. {@link #release} (zero cost) is safe to repeat.
     */
    @Transactional
    public void settle(Reservation reservation, BigDecimal actual) {
        if (reservation.isNone()) {
            return;
        }
        int deleted = jdbc.sql("DELETE FROM budget_reservations WHERE id = ?").param(reservation.id()).update();
        // If the sweeper already released the hold (a very slow request), only the hold is gone:
        // the actual cost must still be recorded, or slow requests would spend for free.
        BigDecimal held = deleted == 0 ? BigDecimal.ZERO : reservation.amount();
        jdbc.sql("""
                UPDATE budget_periods
                SET reserved_inr = GREATEST(reserved_inr - ?, 0), spent_inr = spent_inr + ?, updated_at = now()
                WHERE id = ANY(?::uuid[])""")
                .params(held, actual, uuidArray(reservation.periodIds()))
                .update();
    }

    /** Releases a hold without spending (the call failed or was served from cache). */
    @Transactional
    public void release(Reservation reservation) {
        settle(reservation, BigDecimal.ZERO);
    }

    public List<PeriodUsage> usage(UUID tenantId, UUID apiKeyId) {
        LocalDate today = LocalDate.now(clock.withZone(IST));
        return jdbc.sql("""
                SELECT p.period_type, p.period_start, p.limit_inr, p.spent_inr, p.reserved_inr
                FROM budget_periods p JOIN budget_limits l ON l.api_key_id = p.api_key_id
                WHERE p.tenant_id = ? AND p.api_key_id = ?
                  AND ((p.period_type = 'DAY' AND p.period_start = ? AND l.daily_limit_inr IS NOT NULL)
                    OR (p.period_type = 'MONTH' AND p.period_start = ? AND l.monthly_limit_inr IS NOT NULL))
                ORDER BY p.period_type""")
                .params(tenantId, apiKeyId, today, today.withDayOfMonth(1))
                .query((rs, i) -> new PeriodUsage(rs.getString(1), rs.getObject(2, LocalDate.class),
                        rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5)))
                .list();
    }

    /**
     * Releases holds older than {@link #STALE_AFTER}, left behind if a gateway instance crashed
     * mid-request. The cutoff is well above the longest possible request (streams are capped at
     * a few minutes), so a live request's hold is never released early.
     */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @Transactional
    public void releaseStaleReservations() {
        OffsetDateTime cutoff = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC)).minus(STALE_AFTER);
        record Stale(UUID id, List<UUID> periodIds, BigDecimal amount) {
        }
        List<Stale> stale = jdbc.sql("DELETE FROM budget_reservations WHERE created_at < ? RETURNING id, period_ids, amount_inr")
                .param(cutoff)
                .query((rs, i) -> new Stale(rs.getObject(1, UUID.class), List.of((UUID[]) rs.getArray(2).getArray()), rs.getBigDecimal(3)))
                .list();
        for (Stale s : stale) {
            jdbc.sql("UPDATE budget_periods SET reserved_inr = GREATEST(reserved_inr - ?, 0) WHERE id = ANY(?::uuid[])")
                    .params(s.amount(), uuidArray(s.periodIds()))
                    .update();
        }
        if (!stale.isEmpty()) {
            log.warn("Released {} stale budget reservations", stale.size());
        }
    }

    private static String uuidArray(List<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }
}
