# Prahari AI — Architecture

This document describes the system as built. Decisions and their alternatives are in [adr/](adr). Goals and scope are in [PLAN.md](PLAN.md).

## 1. Components

| Component | Where | Responsibility |
|---|---|---|
| Gateway API | `gateway/web/ChatCompletionsController` | OpenAI-compatible `POST /v1/chat/completions` and `GET /v1/models` |
| Pipeline | `gateway/GatewayService` | Runs every request through the ordered stages below |
| Providers | `provider/*` | `OpenAiCompatibleProvider` (Gemini, Groq, any OpenAI-style API), `SimulatedProvider`, `ProviderRegistry`, `RoutingService` |
| Cache | `cache/*` | `CacheKeys`, `EntityFingerprint`, `ResponseCache`, `CacheRepository` (pgvector) |
| PII | `pii/*` | `PiiDetector`, `Checksums`, `RedactionSession`, `StreamingRestorer` |
| Embeddings | `embedding/*` | `LocalOnnxEmbeddingProvider` (MiniLM, 384 dims), `HashingEmbeddingProvider` |
| Rate limiting | `ratelimit/RateLimiter` | PostgreSQL token bucket |
| Budgets | `budget/BudgetService`, `budget/PricingService` | Reserve/settle accounting, list-price cost |
| Tenancy | `tenancy/*` | API keys, policies, tenant bootstrap |
| Admin API | `admin/*` | Auth, keys, policies, request explorer, metrics, audit |
| Demo | `demo/*` | Scripted scenarios and playground for the public demo |
| Observability | `observability/*` | Async request log writer, live SSE events, maintenance jobs |
| Frontend | `frontend/` | React SPA: landing, live demo, dashboard |

One deployable backend, one PostgreSQL database, one static frontend. No Redis, no queue, no separate vector store.

## 2. Request pipeline

`GatewayService.handle` runs each `/v1/chat/completions` request through these stages. Each stage is timed into `GatewayContext.stageMillis`, which is stored in the request log and drawn as a waterfall in the dashboard.

| # | Stage | What happens | Why here |
|---|---|---|---|
| 1 | **auth** | `ApiKeyService.authenticate`: hash the bearer key, check a short-lived in-memory cache, else look up by prefix and compare in constant time | Before reading the body: unauthenticated callers learn nothing else |
| 2 | **validate** | Model alias exists and is allowed by the policy; `messages` is a non-empty array within limits | Cheap rejection of malformed requests |
| 3 | **rate_limit** | Two token buckets per key: requests/min (cost 1) and tokens/min (estimated prompt + completion tokens) | Abuse is stopped before any expensive work |
| 4 | **pii** | Redact every message's text; `BLOCK` mode rejects with `403 pii_blocked` | Must run before the cache, so the cache never sees raw PII |
| 5 | **cache** | Exact lookup, then semantic lookup with the entity guard | A hit costs nothing, so it is checked before the budget |
| 6 | **budget** | Reserve the estimated cost against daily and monthly limits | Only requests that will reach a provider spend money |
| 7 | **provider** | Route through the alias's provider chain with circuit breakers and fallback | — |
| 8 | **budget** (settle) | Replace the hold with the actual cost from reported usage | Usage is only known after the call |
| 9 | **cache_store** | Store the redacted response if eligible | Failures here are logged and never fail the request |
| 10 | **restore** | Put the original PII values back into the response | Last step before the caller sees the answer |
| 11 | finish | Metrics, async request log, live dashboard event | Off the critical path |

Errors raised as `GatewayException` are rendered in the OpenAI error envelope (`{"error":{"message","type","code"}}`) with the right status and `Retry-After` where relevant. On any error the budget hold is released.

### Streaming

For `stream: true` the controller passes a `StreamSink` (`ServletStreamSink`) that writes server-sent events and flushes after each chunk.

1. `RoutingService.stream` opens the upstream stream **and pulls the first chunk** before returning. If the provider fails before its first token, the next provider is tried.
2. Only then are the response headers committed (`sink.begin`).
3. Each chunk's `delta.content` goes through a per-choice `StreamingRestorer` before it is written.
4. A failure after the first chunk is reported in-band as an SSE `error` event, followed by `[DONE]`.
5. A client disconnect stops the upstream stream (try-with-resources) and is logged as `499 client_disconnected`; the generated tokens are still charged.

The gateway always asks the upstream for `stream_options.include_usage` but forwards the usage chunk only if the caller asked for it. If the provider sends no usage, tokens are estimated (about 4 characters per token) and the log marks them as estimated.

## 3. Data model

Flyway migrations: `backend/src/main/resources/db/migration`. Primary keys are UUIDv7 generated in Java (`common/Ids`), so they are time-ordered.

| Table | Purpose | Notes |
|---|---|---|
| `tenants` | Organisations | The `demo` tenant is created at start |
| `users` | Dashboard users | Roles `OWNER`, `ADMIN`, `VIEWER`; BCrypt hashes |
| `policies` | Per-key behaviour | PII mode and types, cache flags, similarity threshold, TTL, allowed models, rpm/tpm limits, `store_content` |
| `api_keys` | Gateway keys | `prefix` (unique, lookup), `key_hash` (HMAC-SHA-256), status, expiry |
| `budget_limits` | Daily/monthly INR limits per key | Absent row = unlimited |
| `budget_periods` | Spend per key per calendar day/month (IST) | `spent_inr`, `reserved_inr`, `limit_inr`; six decimal places |
| `budget_reservations` | Open holds | Lets a sweeper release holds left by crashed requests |
| `model_pricing` | List price per million tokens (USD) | Effective-dated |
| `cache_entries` | Cached responses | `scope_hash`, `exact_hash`, `embedding vector(384)` with HNSW cosine index, `entity_fingerprint`, redacted prompt and response |
| `request_logs` | One row per request | Status, cache outcome, similarity, tokens, cost, savings, redaction counts, attempts, stage timings, optional redacted content |
| `audit_events` | Admin changes | Append-only |
| `rate_limit_buckets` | Token buckets | One row per key and dimension |

## 4. Cache design

### Keys (`CacheKeys`)

- **Scope** = hash of the model alias, every message except the last user message, and the parameters that change output (`temperature`, `top_p`, `max_tokens`, `max_completion_tokens`, `response_format`, `stop`, `seed`, penalties, `reasoning_effort`). A different system prompt or history can never produce a hit.
- **Exact key** = hash of scope + the final user message with whitespace normalised.
- Keys are computed on the **redacted** request.

### Eligibility

Not cached: `temperature` above 0.3 (configurable; an absent temperature is treated as eligible), tools or functions, `n > 1`, `logprobs`, a last message that is not from the user, non-text content parts, or the `no-store` header. The reason is recorded as the bypass reason.

### Lookup (`ResponseCache.lookup`)

1. Exact match on `(tenant_id, exact_hash)`, not expired.
2. If the policy enables semantic caching: embed the final user message, fetch the 5 nearest entries in the same tenant and scope by cosine distance (pgvector HNSW).
3. Walk candidates from best to worst. Stop at the first one below the policy's similarity threshold (default 0.90). Serve the first one whose **entity fingerprint** equals the request's.
4. If a candidate was above the threshold but its fingerprint differed, the outcome is `guard_blocked`.

### Entity guard (`EntityFingerprint`)

Embeddings put "Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" almost on top of each other (0.996 cosine similarity with MiniLM). The fingerprint is a sorted list of the parts that change meaning:

- PII placeholders, URLs and emails;
- numbers, normalised so that `5,000` equals `5000`;
- tokens mixing letters and digits (order IDs, plan codes);
- negations (`not`, `no`, `never`, `without`, any `n't`);
- month, weekday and relative-day words;
- likely proper nouns: capitalised words that are not at the start of a sentence and not in a small list of common words.

Known gaps: lowercase names, antonyms ("increase" vs "decrease"), and units without numbers are not captured. The similarity threshold is the second line of defence.

### Storage

The cache stores a neutral `CachedCompletion` (redacted text, finish reason, token counts, upstream model), so one entry serves streaming and non-streaming callers. Streamed responses are stored only after the stream completes with `finish_reason: stop`. Responses with tool calls or several choices are not stored. Entries expire after the policy TTL (default 24 h); a maintenance job deletes expired rows.

## 5. PII design

### Detection (`PiiDetector`)

| Type | Shape | Extra validation |
|---|---|---|
| Aadhaar | 12 digits, first digit 2–9, optional spaces or hyphens | Verhoeff checksum |
| PAN | 5 letters, 4 digits, 1 letter | 4th letter must be a valid holder type (P, C, H, F, A, T, B, L, J, G) |
| Card | 13–19 digits with optional separators | Luhn checksum |
| UPI | `handle@psp` | Not followed by a domain suffix (that is an email) |
| IFSC | 4 letters, `0`, 6 alphanumerics | — |
| Phone | Optional `+91`/`0`, starts 6–9, 10 digits | No digit immediately before or after |
| Email | Standard shape | — |

Matches that overlap are resolved by length (longest wins), then by type order.

### Redaction and restore (`RedactionSession`)

- Each distinct value gets a stable placeholder within the request: `[AADHAAR_1]`, `[PAN_1]`, `[UPI_2]`. The same value always maps to the same placeholder, so the model can still reason about it.
- The placeholder-to-value map lives only in memory for the request. It is never logged or stored.
- `restore` replaces known placeholders; unknown ones are left alone.
- Counts per type are stored; values never are.

### Streaming restore (`StreamingRestorer`)

A placeholder can be split across chunks (`"... [AAD"` then `"HAAR_1] ..."`). The restorer holds back any tail starting at the last `[` that could still become a placeholder (pattern `\[[A-Z]{0,7}(_\d{0,4})?$`, shorter than the longest placeholder). Everything before it is restored and emitted. The hold-back is at most 13 characters, and it is flushed when the choice finishes or the stream ends.

## 6. Budgets (`BudgetService`)

Reserve-then-settle, like a card authorization hold:

1. **Reserve.** Estimate cost from estimated tokens and the price of the first provider in the chain. For each active period (day, month), make sure the period row exists, then run one conditional update:
   ```sql
   UPDATE budget_periods SET reserved_inr = reserved_inr + :amount
   WHERE api_key_id = :key AND period_type = :type AND period_start = :start
     AND spent_inr + reserved_inr + :amount <= limit_inr
   RETURNING id
   ```
   No row returned means the budget is exhausted: `429 insufficient_quota`. Both periods are reserved in one transaction, so a failure on the month rolls back the day. A row in `budget_reservations` records the hold.
2. **Settle.** Delete the reservation row; if it existed, subtract the hold and add the actual cost. Actual cost may exceed the hold slightly; it is still recorded.
3. **Release.** Settle with zero on errors.
4. **Sweep.** Every 5 minutes, holds older than 10 minutes are released (crash safety). Deleting the reservation row first makes settle and sweep mutually exclusive.

Limits are cached in memory for 30 seconds. Periods use the Asia/Kolkata calendar.

## 7. Rate limiting (`RateLimiter`)

A token bucket per key and dimension, stored in `rate_limit_buckets`. Refill, check and take happen in one statement under the row lock:

```sql
INSERT INTO rate_limit_buckets AS b (bucket_key, tokens, updated_at)
VALUES (:key, :capacity - :cost, clock_timestamp())
ON CONFLICT (bucket_key) DO UPDATE
SET tokens = LEAST(:capacity, b.tokens + elapsed_seconds * :rate) - :cost,
    updated_at = clock_timestamp()
WHERE LEAST(:capacity, b.tokens + elapsed_seconds * :rate) >= :cost
RETURNING tokens
```

No row returned means rejected; a second query computes `Retry-After`. Buckets: `rpm:<key>`, `tpm:<key>`, `login:<ip>`, `demo-ip:<ip>`, and a global `demo-real-calls` bucket for the playground's real-provider quota.

## 8. Resilience (`RoutingService`)

### Error classification (`ProviderException`)

| Retryable (fall back) | Not retryable (return at once) |
|---|---|
| Connection failure, timeout, 408, 429, 5xx, open circuit | 400, 401, 403, 404, other 4xx, malformed stream chunk, in-stream error |

A non-retryable error does not count against the circuit breaker: the provider is healthy, the request was wrong. If every provider fails, the caller gets `503 all_providers_failed` with the last error.

### Circuit breaker settings

One breaker per provider name: count-based window of 20 calls, minimum 5 calls, opens at 50% failures or 80% slow calls (slower than 20 s), stays open 15 s, then allows 2 trial calls. An open breaker is skipped without a network call and recorded as a `skipped` attempt.

### Timeouts

Connect timeout 3 s (shared JDK `HttpClient`). Request timeout 60 s for non-streaming calls and until response headers for streaming calls. There is no idle timeout between stream chunks yet.

## 9. Observability

**Metrics** (Micrometer, exposed at `/actuator/prometheus` on the internal management port `MANAGEMENT_PORT`, default 9091, which is never published):

| Metric | Tags |
|---|---|
| `prahari_request_duration` (timer, histogram) | `model`, `status`, `cache` |
| `prahari_requests_total` | `model`, `status`, `cache`, `provider` |
| `prahari_stage_duration_ms` (summary, p50/p95/p99) | `stage` |
| `prahari_tokens_total` | `direction` (`prompt`, `completion`) |
| `prahari_redactions_total` | `type` |
| `prahari_provider_failures_total` | `provider`, `reason` |
| `prahari_cost_inr_total`, `prahari_saved_inr_total` | `model` |
| `prahari_fallbacks_total` | `from`, `to` |
| `prahari_circuit_state` (gauge: 0 closed, 1 half-open, 2 open) | `provider` |
| `prahari_request_logs_dropped_total` | — |
| `prahari_request_log_queue_size` (gauge) | — |

**Request log.** `RequestLogWriter` puts entries in a bounded queue (10,000) and a virtual thread inserts them in batches of up to 200. A full queue drops entries and counts them. On shutdown the queue is drained.

**Live events.** `LiveEvents` pushes each finished request to the tenant's open dashboards over SSE. Failed subscribers are dropped.

**Logs.** The request ID is in the MDC. `LOG_FORMAT=ecs` switches to JSON. No prompt text or PII values are logged.

**Probes.** `/livez` and `/readyz` are public on the main port; readiness includes the database. All actuator endpoints (health details, info, Prometheus) live on the internal management port.

## 10. Security model

- **Gateway callers** use API keys: `pk_live_` + 8-char lookup ID + 32-char secret. Only `HMAC-SHA-256(pepper, key)` is stored. Verification is a prefix lookup plus `MessageDigest.isEqual`. The full key is shown once at creation.
- **Dashboard users** get a JWT (HS256, 8 h) in an `httpOnly`, `SameSite=Strict` cookie (`Secure` behind HTTPS). State-changing admin calls need a CSRF token (Spring Security SPA mode: `XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). `/v1/**` uses no cookies, so CSRF does not apply there.
- **Roles.** `VIEWER` (the public demo login) can read but not write; write endpoints require `OWNER` or `ADMIN`.
- **Tenant isolation.** Every admin query filters by the tenant ID from the session; nothing takes a tenant ID from the client.
- **Login protection.** 10 attempts per minute per IP; constant-time path for unknown emails.
- **Input limits.** Body size (1 MB) and message count (200).
- **Secrets** come only from environment variables; `.env` is git-ignored.
- **Privacy by default.** Cache and logs hold redacted text; content is stored in logs only when the policy's `store_content` is on.

## 11. Failure modes

| Failure | Behaviour |
|---|---|
| Database down | Authentication of uncached keys, rate limiting, cache and budgets fail; requests return `500 internal_error` with a request ID. `/readyz` reports not-ready because readiness includes the database, so the platform stops routing traffic. Keys verified in the last 30 s still authenticate, but later stages need the database. |
| One provider down | Retryable errors fall back to the next provider; after enough failures the circuit opens and the provider is skipped for 15 s. |
| All providers down | `503 all_providers_failed`, budget hold released. |
| Provider fails mid-stream | In-band SSE error event, then `[DONE]`; no fallback (the caller already has partial output). |
| Client disconnects mid-stream | Upstream stream closed; logged as `499 client_disconnected`; generated tokens charged. |
| Crash with an open budget hold | The `budget_reservations` row remains; the sweeper releases it after 10 minutes. |
| Request-log queue full | Entries dropped and counted in `prahari_request_logs_dropped_total`; requests are not slowed. |
| Crash with queued logs | Queued entries are lost (accepted trade-off, ADR-0012). |
| Cache write fails | Logged as a warning; the response is still returned. |
| Embedding model missing at start | Falls back to hashing embeddings and logs a warning. |
