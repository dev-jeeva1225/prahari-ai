-- Per-request costs are fractions of a rupee (often below 0.01), so four decimal places
-- rounded them away. Budgets now keep the same six-decimal precision as request logs.
ALTER TABLE budget_periods
    ALTER COLUMN limit_inr    TYPE NUMERIC(16,6),
    ALTER COLUMN spent_inr    TYPE NUMERIC(16,6),
    ALTER COLUMN reserved_inr TYPE NUMERIC(16,6);
ALTER TABLE budget_limits
    ALTER COLUMN daily_limit_inr   TYPE NUMERIC(16,6),
    ALTER COLUMN monthly_limit_inr TYPE NUMERIC(16,6);
ALTER TABLE budget_reservations
    ALTER COLUMN amount_inr TYPE NUMERIC(16,6);
