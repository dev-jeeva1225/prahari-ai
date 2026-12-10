-- Semantic cache hardening.

-- Which embedding model produced the vector. Semantic lookups only compare vectors from the same
-- model, so a fallback to the hashing provider can never match MiniLM vectors. Rows stored before
-- this column existed have no model and are kept for exact matching only until they expire.
ALTER TABLE cache_entries ADD COLUMN embedding_model TEXT;

-- A vector with no direction gives a NaN cosine similarity; keep those rows for exact matching only.
UPDATE cache_entries SET embedding = NULL WHERE embedding IS NOT NULL AND vector_norm(embedding) = 0;

-- One entry per exact key: keep the newest, then enforce it so concurrent identical misses
-- cannot store duplicates.
DELETE FROM cache_entries a
USING cache_entries b
WHERE a.tenant_id = b.tenant_id
  AND a.exact_hash = b.exact_hash
  AND (a.created_at, a.id) < (b.created_at, b.id);

DROP INDEX IF EXISTS idx_cache_exact;
CREATE UNIQUE INDEX uq_cache_exact ON cache_entries (tenant_id, exact_hash);
