-- Broader PII coverage: bank account numbers, postal addresses and a per-policy deny-list.

-- Terms a policy always masks, such as a client or project name.
ALTER TABLE policies ADD COLUMN pii_custom_terms TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[];

-- A policy that masked every type before keeps masking every type. Without this, the new types
-- would be missing from it, and the gateway would skip the cache for its requests because a
-- partial policy may leave raw PII in the prompt.
UPDATE policies
SET pii_types = pii_types || ARRAY['ACCOUNT','ADDRESS','CUSTOM']
WHERE pii_types @> ARRAY['AADHAAR','PAN','CARD','UPI','IFSC','PHONE','EMAIL'];

ALTER TABLE policies ALTER COLUMN pii_types
    SET DEFAULT ARRAY['AADHAAR','PAN','CARD','UPI','IFSC','PHONE','EMAIL','ACCOUNT','ADDRESS','CUSTOM'];

-- Entries stored before this version were redacted without the new types, so they may hold raw
-- account numbers or addresses. The cache is only an optimisation: drop them.
DELETE FROM cache_entries;
