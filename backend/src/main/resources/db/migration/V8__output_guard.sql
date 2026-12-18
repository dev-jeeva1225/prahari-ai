-- Output guard: phrases a policy never lets the model say, and what to do when it does.
-- MASK replaces each phrase with [REMOVED]; REPLACE swaps the whole reply for a safe answer.
ALTER TABLE policies ADD COLUMN output_banned_terms TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[];
ALTER TABLE policies ADD COLUMN output_action TEXT NOT NULL DEFAULT 'MASK'
    CHECK (output_action IN ('MASK', 'REPLACE'));
ALTER TABLE policies ADD COLUMN output_replacement TEXT
    CHECK (output_replacement IS NULL OR char_length(output_replacement) <= 500);

-- What the guard did to each reply: MASK or REPLACE, and how many phrases it found.
ALTER TABLE request_logs ADD COLUMN output_guard_action TEXT;
ALTER TABLE request_logs ADD COLUMN output_guard_hits INTEGER NOT NULL DEFAULT 0;
