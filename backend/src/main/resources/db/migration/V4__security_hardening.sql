-- Security and budget hardening.

-- Dashboard sessions carry this version; bumping it (logout, password change) revokes every
-- session issued before, even though the session token itself is stateless.
ALTER TABLE users ADD COLUMN token_version INTEGER NOT NULL DEFAULT 0;

-- Limits can never be negative (the API validates this too).
ALTER TABLE budget_limits
    ADD CONSTRAINT budget_limits_daily_non_negative CHECK (daily_limit_inr IS NULL OR daily_limit_inr >= 0),
    ADD CONSTRAINT budget_limits_monthly_non_negative CHECK (monthly_limit_inr IS NULL OR monthly_limit_inr >= 0);

-- List prices for the real models routed by prahari/smart, in USD per million tokens, so budgets
-- apply to them and the dashboard shows their cost. Approximate public list prices at the time of
-- writing, rounded up so estimates err on the side of caution. Free-tier keys are not billed,
-- but costs are always shown "estimated at list price". Add a newer row (later effective_from)
-- when prices change, or a row per model when GEMINI_MODEL / GROQ_MODEL point elsewhere.
INSERT INTO model_pricing (model, provider, input_per_mtok, output_per_mtok, effective_from) VALUES
    ('gemini-flash-latest', 'gemini', 0.50, 3.00, DATE '2026-01-01'),
    ('openai/gpt-oss-20b',  'groq',   0.10, 0.50, DATE '2026-01-01')
ON CONFLICT DO NOTHING;

-- The public demo invites visitors to type personal details. Anything the detector misses
-- (names, addresses) must not be stored or shown to other anonymous viewers.
UPDATE policies SET store_content = FALSE, updated_at = now()
WHERE name = 'default' AND tenant_id = (SELECT id FROM tenants WHERE slug = 'demo');
