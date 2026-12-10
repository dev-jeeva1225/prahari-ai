-- Token buckets for rate limiting. One row per (key, dimension). Updated with a single
-- atomic upsert, so limits hold across gateway instances without Redis.
CREATE TABLE rate_limit_buckets (
    bucket_key  TEXT PRIMARY KEY,
    tokens      DOUBLE PRECISION NOT NULL,
    updated_at  TIMESTAMPTZ      NOT NULL DEFAULT clock_timestamp()
);
