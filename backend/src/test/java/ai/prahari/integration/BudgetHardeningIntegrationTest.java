package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import ai.prahari.budget.BudgetService;
import ai.prahari.budget.PricingService;
import ai.prahari.provider.Usage;
import ai.prahari.tenancy.Policy;

/** Budget edge cases that previously let spend go unrecorded. */
class BudgetHardeningIntegrationTest extends IntegrationTestBase {

    @Autowired
    PricingService pricing;

    @Test
    void settleAfterTheSweeperReleasedTheHoldStillRecordsSpend() {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("10"));
        BudgetService.Reservation r = budgets.reserve(tenantId(), issued.id(), new BigDecimal("2"));
        // What the sweeper does to a hold it considers stale.
        jdbc.sql("UPDATE budget_reservations SET created_at = now() - interval '1 hour' WHERE id = ?").param(r.id()).update();
        budgets.releaseStaleReservations();

        budgets.settle(r, new BigDecimal("3"));

        var usage = budgets.usage(tenantId(), issued.id()).getFirst();
        assertThat(usage.spentInr()).isEqualByComparingTo("3");
        assertThat(usage.reservedInr()).isEqualByComparingTo("0");
    }

    @Test
    void sweeperLeavesHoldsOfRequestsThatAreStillRunning() {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("10"));
        BudgetService.Reservation r = budgets.reserve(tenantId(), issued.id(), new BigDecimal("2"));
        // A long stream: older than the old 10-minute cutoff, younger than the new one.
        jdbc.sql("UPDATE budget_reservations SET created_at = now() - interval '12 minutes' WHERE id = ?").param(r.id()).update();
        budgets.releaseStaleReservations();

        assertThat(budgets.usage(tenantId(), issued.id()).getFirst().reservedInr()).isEqualByComparingTo("2");
        budgets.release(r);
    }

    @Test
    void removingAndReaddingALimitDoesNotResetSpend() {
        var issued = key(policy(Policy.PiiMode.REDACT, 1000), new BigDecimal("10"));
        budgets.settle(budgets.reserve(tenantId(), issued.id(), new BigDecimal("4")), new BigDecimal("4"));

        budgets.setLimits(tenantId(), issued.id(), null, null);
        assertThat(budgets.usage(tenantId(), issued.id())).isEmpty();
        budgets.setLimits(tenantId(), issued.id(), new BigDecimal("10"), null);

        assertThat(budgets.usage(tenantId(), issued.id()).getFirst().spentInr()).isEqualByComparingTo("4");
    }

    @Test
    void realModelsArePricedAndUnpricedRealModelsAreNeverFree() {
        Usage usage = new Usage(1_000_000, 1_000_000, false);
        // Seeded list prices for the configured real models.
        assertThat(pricing.costInr("gemini", "gemini-flash-latest", usage)).isPositive();
        assertThat(pricing.costInr("groq", "openai/gpt-oss-20b", usage)).isPositive();
        // A model nobody priced is charged the conservative default rate, not zero.
        assertThat(pricing.costInr("gemini", "some-new-model", usage)).isPositive();
        // Simulated models stay free unless priced.
        assertThat(pricing.costInr("simulated-primary", "sim-unknown", usage)).isZero();
    }
}
