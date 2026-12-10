package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import ai.prahari.budget.BudgetService;
import ai.prahari.common.GatewayException;
import ai.prahari.ratelimit.RateLimiter;
import ai.prahari.tenancy.Policy;

/** Budgets and rate limits must hold under concurrent requests with no locks in Java. */
class ConcurrencyIntegrationTest extends IntegrationTestBase {

    @Autowired
    RateLimiter rateLimiter;

    @Test
    void parallelReservationsNeverOverspend() throws Exception {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("10"));
        int successes = runParallel(100, () -> {
            try {
                budgets.reserve(tenantId(), issued.id(), BigDecimal.ONE);
                return true;
            } catch (GatewayException e) {
                assertThat(e.code()).isEqualTo("insufficient_quota");
                return false;
            }
        });

        assertThat(successes).isEqualTo(10);
        var usage = budgets.usage(tenantId(), issued.id()).getFirst();
        assertThat(usage.reservedInr().add(usage.spentInr())).isEqualByComparingTo("10");
    }

    @Test
    void settleMovesReservationToSpentAndReleaseFreesIt() {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("10"));
        BudgetService.Reservation a = budgets.reserve(tenantId(), issued.id(), new BigDecimal("4"));
        BudgetService.Reservation b = budgets.reserve(tenantId(), issued.id(), new BigDecimal("4"));
        budgets.settle(a, new BigDecimal("1.5"));
        budgets.release(b);
        budgets.release(b); // idempotent
        var usage = budgets.usage(tenantId(), issued.id()).getFirst();
        assertThat(usage.spentInr()).isEqualByComparingTo("1.5");
        assertThat(usage.reservedInr()).isEqualByComparingTo("0");
    }

    @Test
    void parallelRateLimitAdmitsOnlyCapacity() throws Exception {
        String bucket = "test:" + UUID.randomUUID();
        int allowed = runParallel(50, () -> rateLimiter.tryAcquire(bucket, 10, 1).isEmpty());
        // 10 tokens of capacity; refill during the test (10/min) can add at most one more.
        assertThat(allowed).isBetween(10, 11);
        assertThat(rateLimiter.tryAcquire(bucket, 10, 1)).hasValueSatisfying(wait -> assertThat(wait.toSeconds()).isPositive());
    }

    private static int runParallel(int n, Callable<Boolean> task) throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(task));
            }
            int ok = 0;
            for (Future<Boolean> f : futures) {
                if (f.get()) {
                    ok++;
                }
            }
            return ok;
        }
    }
}
