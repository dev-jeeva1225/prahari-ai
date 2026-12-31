# Prahari AI — Architecture

This document describes the system as built. Decisions and their alternatives are in [adr/](adr). Goals and scope are in [PLAN.md](PLAN.md).

## 1. Components

| Component | Where | Responsibility |
|---|---|---|
| Gateway API | `gateway/web/ChatCompletionsController` | OpenAI-compatible `POST /v1/chat/completions` and `GET /v1/models` |
| Pipeline | `gateway/GatewayService` | Runs every request through the ordered stages below |
| Providers | `provider/*` | `OpenAiCompatibleProvider` (Gemini, Groq, any OpenAI-style API), `SimulatedProvider`, `ProviderRegistry`, `RoutingService` |
| Cache | `cache/*` | `CacheKeys`, `EntityFingerprint`, `ContentGuard`, `ResponseCache`, `CacheRepository` (pgvector) |
| PII | `pii/*` | `PiiDetector` (registry of `Detector`s: `RegexDetector`, `AddressDetector`, `CustomTermsDetector`, `NameDetector`), `Checksums`, `RedactionSession`, `StreamingRestorer`; opt-in name model `OnnxNameModel` behind `LoadingNameFinder` (wired by `common/NameDetectionConfig`) |
| Embeddings | `embedding/*` | `LocalOnnxEmbeddingProvider` (MiniLM, 384 dims), `HashingEmbeddingProvider` |
| Rate limiting | `ratelimit/RateLimiter` | PostgreSQL token bucket |
| Budgets | `budget/BudgetService`, `budget/PricingService` | Reserve/settle accounting, list-price cost |
| Tenancy | `tenancy/*` | API keys, policies, tenant bootstrap |
| Admin API | `admin/*` | Auth, keys, policies, request explorer, metrics, audit |
| Demo | `demo/*` | Scripted scenarios and playground for the public demo |
| Ask Prahari | `ask/*` | Docs assistant: `DocsIndex` (BM25 + vectors in memory), `DocsSearch` (hybrid ranking), `AskService` (cited answers through the gateway) |
| Observability | `observability/*` | Async request log writer, live SSE events, maintenance jobs |
| Frontend | `frontend/` | React SPA: landing, live demo, user guide, docs, sign-in, dashboard |

One deployable backend, one PostgreSQL database, one static frontend. No Redis, no queue, no separate vector store.

## 2. Request pipeline

`GatewayService.handle` runs each `/v1/chat/completions` request through these stages. Each stage is timed into `GatewayContext.stageMillis`, which is stored in the request log and drawn as a waterfall in the dashboard.

| # | Stage | What happens | Why here |
|---|---|---|---|
| 1 | **auth** | `ApiKeyService.authenticate`: hash the bearer key, check a short-lived in-memory cache, else look up by prefix and compare in constant time | Before reading the body: unauthenticated callers learn nothing else |
| 2 | **validate** | Model alias exists and is allowed by the policy; `messages` is a non-empty array of at most 200 objects with a `role`; `n` must be 1 | Cheap rejection of malformed requests |
| 3 | **rate_limit** | Two token buckets per key: requests/min (cost 1) and tokens/min (estimated prompt + completion tokens) | Abuse is stopped before any expensive work |
| 4 | **pii** | Redact every message's text and every tool-call `arguments` string; `BLOCK` mode rejects with `403 pii_blocked`. A policy with `PERSON` whose name model is not ready gets `503 pii_detector_unavailable` | Must run before the cache, so the cache never sees raw PII |
| 5 | **cache** | Exact lookup, then semantic lookup with the entity guard | A hit costs nothing, so it is checked before the budget |
| 6 | **budget** | Reserve the estimated cost against daily and monthly limits | Only requests that will reach a provider spend money |
| 7 | **provider** | Route through the alias's provider chain with circuit breakers and fallback | — |
| 8 | **budget** (settle) | Replace the hold with the actual cost from reported usage | Usage is only known after the call |
| 9 | **cache_store** | Store the redacted response if eligible | Failures here are logged and never fail the request. A failed cache *lookup* is also skipped (`prahari_cache_errors_total`), and the request goes upstream |
| 10 | **output_guard** | Mask or replace the policy's banned phrases in the answer (section 5, Output guard) | After the cache store, so the cache keeps the provider's text; before restore, so the caller's own values are never matched |
| 11 | **restore** | Put the original PII values back into the response content and tool-call arguments | Last step before the caller sees the answer |
| 12 | finish | Metrics, async request log, live dashboard event | Off the critical path |

Errors raised as `GatewayException` are rendered in the OpenAI error envelope (`{"error":{"message","type","param","code"}}`) with the right status and `Retry-After` where relevant. On an error before any output reached the caller, the budget hold is released; a stream that fails midway is settled with estimated tokens instead (see failure modes).

### Streaming

For `stream: true` the controller passes a `StreamSink` (`ServletStreamSink`) that writes server-sent events and flushes after each chunk.

1. `RoutingService.stream` opens the upstream stream **and pulls the first chunk** before returning. If the provider fails before its first token, the next provider is tried.
2. Only then are the response headers committed (`sink.begin`).
3. Each chunk's `delta.content` goes through a per-choice `StreamingOutputGuard` (when the policy bans phrases) and then a per-choice `StreamingRestorer`, and streamed tool-call arguments through one restorer per (choice, tool index), before the chunk is written. Held-back text is flushed into the chunk that carries `finish_reason`.
4. A failure after the first chunk is reported in-band as an SSE `error` event, followed by `[DONE]`.
5. A client disconnect stops the upstream stream (try-with-resources) and is logged as `499 client_disconnected`; the generated tokens are still charged.

The gateway always asks the upstream for `stream_options.include_usage` but forwards the usage chunk only if the caller asked for it. If the provider sends no usage, tokens are estimated (about 4 characters per token) and the log marks them as estimated.

## 3. Data model

Flyway migrations: `backend/src/main/resources/db/migration`. Primary keys are UUIDv7 generated in Java (`common/Ids`), so they are time-ordered.

| Table | Purpose | Notes |
|---|---|---|
| `tenants` | Organisations | The `demo` tenant is created at start |
| `users` | Dashboard users | Roles `OWNER`, `ADMIN`, `VIEWER`; BCrypt hashes |
| `policies` | Per-key behaviour | PII mode and types, deny-list terms (`pii_custom_terms`), banned answer phrases with their action and safe reply (`output_banned_terms`, `output_action`, `output_replacement`), cache flags, similarity threshold, TTL, allowed models, rpm/tpm limits, `store_content` |
| `api_keys` | Gateway keys | `prefix` (unique, lookup), `key_hash` (HMAC-SHA-256), status, expiry |
| `budget_limits` | Daily/monthly INR limits per key | Absent row = unlimited |
| `budget_periods` | Spend per key per calendar day/month (IST) | `spent_inr`, `reserved_inr`, `limit_inr`; six decimal places |
| `budget_reservations` | Open holds | Lets a sweeper release holds left by crashed requests |
| `model_pricing` | List price per million tokens (USD) | Effective-dated |
| `cache_entries` | Cached responses | `scope_hash`, `exact_hash`, `embedding vector(384)` with HNSW cosine index, `entity_fingerprint`, redacted prompt and response |
| `request_logs` | One row per request | Status, cache outcome, similarity, tokens, cost, savings, redaction counts, attempts, stage timings, output guard action and hits, optional redacted content (masked, then capped at 8,000 characters) |
| `audit_events` | Admin changes | Append-only; purged after 180 days (`PRAHARI_AUDIT_RETENTION_DAYS`) |
| `rate_limit_buckets` | Token buckets | One row per key and dimension |
| `doc_embeddings` | Ask Prahari vectors | `(model, text_hash)` key, `embedding vector(384)`; no index, searched in memory |

## 4. Cache design

### Keys (`CacheKeys`)

- **Scope** = hash of the model alias, every message except the last one (role, normalised content, `name`, tool calls, `tool_call_id`, `function_call`), the last message's `name`, and every other top-level field of the request, sorted by name. Left out are only fields that are keyed separately or do not change the answer: `messages`, `model`, `stream`, `stream_options`, `user`, `metadata`, `store`, `n`, `service_tier`, `safety_identifier`, `prompt_cache_key`. So a parameter that only one provider knows still separates answers. A different system prompt or history can never produce a hit.
- **Exact key** = hash of scope + the final user message with whitespace normalised (line endings unified, trailing spaces dropped, runs of inline spaces collapsed; leading indentation and line breaks kept, because they carry meaning in code).
- Keys are computed on the **redacted** request.

### Eligibility

Not cached: `temperature` above 0.3 (configurable; an absent temperature is treated as eligible), tools, functions or `tool_choice`, `n > 1`, `logprobs`, a last message that is not from the user, non-text content parts, the `no-store` header, or a policy with caching off. The cache is also bypassed when the PII mode is `ALLOW` or the policy masks only some rule-based types **and** a probe with all rule-based types (`PiiType.STANDARD`) still finds PII, so raw PII is never written to the cache. Names (`PERSON`) are opt-in and not part of this check (ADR-0015). The reason is kept on the request context (`GatewayContext.cacheBypassReason`) for debugging; it is not written to the request log or headers, which show only the outcome `bypass`.

### Lookup (`ResponseCache.lookup`)

1. Exact match on `(tenant_id, exact_hash)`, not expired.
2. If the policy enables semantic caching and the final user message fits the embedding model (at most 128 tokens; longer prompts would be silently truncated, so they are exact-only), embed it. A zero, NaN or infinite vector skips the semantic step.
3. Fetch the 5 nearest entries in the same tenant, scope **and embedding model** (`embedding_model`, so MiniLM and hashing vectors are never compared) by cosine distance (pgvector HNSW). On pgvector 0.8 or newer the query first sets `hnsw.iterative_scan = relaxed_order`, so the index keeps scanning until enough rows pass the filters; a materialised CTE restores exact distance order.
4. Walk candidates from best to worst. Stop at the first one below the policy's similarity threshold (default 0.90). Serve the first one whose **entity fingerprint** equals the request's **and** that the **content guard** accepts.
5. If a candidate was above the threshold but failed either check, the outcome is `guard_blocked`.

### Entity guard (`EntityFingerprint`)

Embeddings put "Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" almost on top of each other (cosine similarity above 0.99 with MiniLM; the ₹500 vs ₹5000 refund pair measured 0.9965 locally). The fingerprint lists the parts that change meaning:

- PII placeholders, URLs and emails;
- numbers, normalised so that `5,000` equals `5000` and digits of other scripts equal ASCII ones (`₹५००` equals `₹500`);
- comparison and arithmetic signs right before a number (`x > 5` differs from `x < 5`), but not the dash or slash inside a date or range;
- currencies (`₹`, `rs`, `inr`, `rupees`, `$`, `usd`, ...), scale words (`hundred`, `thousand`, `lakh`, `crore`, `million`, `billion`, `percent`/`%`) and units right after a number (`days`, `kg`, `gb`, `am`, `pm`, ...), bound to the number they qualify: `₹5 lakh` becomes `num:5:lakh:inr`, so "5 lakh" and "5 crore" differ, and "₹500" equals "500 rupees";
- tokens mixing letters and digits (order IDs, plan codes);
- negations (`not`, `no`, `never`, `none`, `without`, `cannot`, any `n't`);
- polar words such as `enable`/`disable`, `credit`/`debit`, `buy`/`sell`, `above`/`below`, with their inflections;
- month, weekday and relative-day words;
- the word that `from` refers to (`from savings`), so "from savings to current" differs from "from current to savings";
- acronyms (all-caps words such as `UPI`, `KYC`) and likely proper nouns: capitalised words that are not at the start of a sentence and not in a list of common words.

Parts are grouped by kind and keep their order **within** a kind ("from Ravi to Amit" differs from "from Amit to Ravi"), but not across kinds ("pay Meera on Saturday" equals "on Saturday pay Meera").

### Content guard (`ContentGuard`)

When fingerprints are equal, `ContentGuard.conflicts` makes two more checks on ordinary words:

- **Swapped modifier.** A content word shared by both prompts whose neighbour differs ("shipping policy" vs "return policy", "landlord Ravi" vs "landlord Amit").
- **Echoed name.** The cached answer names someone (a capitalised word mid-sentence) who appears in the cached prompt but not in the new one, so a "Dear Ravi Kumar, ..." answer is never served to a request about someone else.

Known gaps: lowercase names and meaning carried by unpaired words (the held-out eval's one false hit is "Mark the invoice as paid" vs "as unpaid"). The similarity threshold is the last line of defence. Measured rates are in `evals/results/cache-eval.md`.

### Storage

The cache stores a neutral `CachedCompletion` (redacted text, finish reason, token counts, upstream model), so one entry serves streaming and non-streaming callers. Streamed responses are stored only after the stream completes with `finish_reason: stop`. Responses with tool calls or several choices are not stored. Entries expire after the policy TTL (default 24 h); a maintenance job deletes expired rows.

## 5. PII design

### Detection (`PiiDetector`)

Each type is one or more `Detector`s in `PiiDetector.BUILT_IN` (ADR-0013). Most are a `RegexDetector`: a pattern for the shape plus a validator. Addresses use `AddressDetector`; a policy's deny-list uses `CustomTermsDetector`, built per request from the policy's terms. Person names use `NameDetector`, which asks the server's `NameFinder` (a local NER model, ADR-0015) and runs only when the policy includes `PERSON`.

| Type | Shape | Extra validation |
|---|---|---|
| Aadhaar | 12 digits, first digit 2–9, optional spaces or hyphens | Verhoeff checksum |
| Aadhaar, labelled | 12 digits, or a 16-digit Virtual ID, within 25 characters after the word *Aadhaar* (`aadhar`, `adhaar`, any case) or *UIDAI* | None: the label is the evidence, so a mistyped or made-up number the customer calls an Aadhaar is still masked |
| PAN inside a GSTIN | 15 characters: 2 digits, a PAN, an entity character (digit or letter), `Z`, a check character | PAN holder type and the GSTIN mod-36 check character; the whole GSTIN is masked as `PAN` |
| PAN | 5 letters, 4 digits, 1 letter | 4th letter must be a valid holder type (P, C, H, F, A, T, B, L, J, G) |
| Card | 13–19 digits with optional separators. `CardDetector` also finds a card next to another number, such as an expiry date or CVV, when it is written 4-4-4-4, 4-6-5, 4-6-4 or without separators | Luhn checksum |
| UPI | `handle@psp` | Not followed by a domain suffix (that is an email) |
| IFSC | 4 letters, `0`, 6 alphanumerics | — |
| Phone | Optional `+91`/`91`/`0`, starts 6–9, 10 digits | No digit or `+` immediately before, no digit after |
| Email | Standard shape | — |
| Bank account | 9–18 digits right after a label: `a/c`, `acct`, `acc`, `account` or `khata`, optionally a dot, `no`/`number`/`#` and `is`/`:`/`-`. JSON keys such as `account_number` and `accountNumber` count as labels | Not one repeated digit. Without a label a digit run is never an account |
| Address | Text ending in a 6-digit PIN code: the earliest of the short comma- or line-separated segments before it that holds an address word (road, nagar, sector, colony, ...) or a numbered unit (Flat 302, H.No 8-2-293), plus a short house number just before | No function words (to, the, grew, code, ...) between the start and the PIN code; stops at `:`, `;`, `?`, `!`, a blank line or a sentence end. A label before the PIN code (`PIN:`, `Pin code`) is skipped |
| Custom | The policy's deny-list terms, whole words, any case, longest first | Terms are quoted, never read as regular expressions |
| Secret | Opt-in per policy (ADR-0017). A credential's own shape (JWT, PEM private key, vendor prefix, `Authorization` header, password in a URL), or a label such as `password`, `api_key` or `token` next to the value | The weaker the separator, the more the value must look like a secret; variables, calls, masks and placeholders are not values |
| Person | Names found by distilbert-NER (int8 ONNX), opt-in: the server needs `PRAHARI_PII_NAMES_ENABLED=true` and the policy needs `PERSON` | Honorifics, greetings, Hinglish particles, punctuation and a possessive `'s` trimmed; spans under two letters dropped. All-lowercase text is capitalised for the model only |

**Person names (ADR-0015).** `PiiType.STANDARD` holds every type above except the opt-in `SECRET` and `PERSON`: what a new policy masks, always available. Names need a model:

- `OnnxNameModel` has a 20 s deadline per call across pieces, and cuts the text at whitespace into pieces of at most 1,000 characters, splits again any piece over 512 tokens, labels each word by its first sub-token, joins name words separated only by spaces, tabs or dots (not line breaks), and maps the tokenizer's code-point offsets to UTF-16 positions. Inference runs on one platform thread (`NativeCallPool`, 64 queued calls, 10 s timeout).
- `LoadingNameFinder` loads the model on a background thread after startup (about 40 s at 0.1 CPU), then caches results by the SHA-256 of the text (4,096 entries, 30 minutes; digests and positions only), because chat clients resend the whole conversation each turn.
- **Fails closed.** Until the model is `READY`, or when a call is rejected, times out or fails, `find` throws and the gateway answers `503 pii_detector_unavailable` with `Retry-After: 15`; nothing goes upstream. `GET /api/v1/pii/status` reports `OFF`, `LOADING`, `READY` or `FAILED`, and the policies API refuses `PERSON` while it is `OFF` or `FAILED`.

Matching runs on a **folded** copy of the text of the same length: Unicode digits (for example Devanagari) become ASCII digits, non-breaking and other special spaces become spaces, Unicode dashes become `-`, and fullwidth characters become ASCII. Positions therefore stay valid in the original, and the original value is what gets masked.

A number next to an ID does not hide it: a date, phone number or PIN code after an Aadhaar, account or address is read as a separate value. A short digit group that continues the same number still rejects the match.

Matches that overlap are resolved by length (longest wins), then by type order (`EMAIL, ACCOUNT, AADHAAR, PAN, CARD, UPI, IFSC, PHONE, ADDRESS, CUSTOM, SECRET`, so a labelled account number wins over the same digits read as an Aadhaar), then position. Aadhaar, card and phone matches inside a UUID are dropped first. Accepted matches are kept in a sorted map, so each candidate is checked only against its two neighbours (O(n log n) even on dense input). A deny-list term or secret that only partly overlaps another match is merged with it, so no part of it stays visible. Names (`PERSON`) are settled after all of these: a rule match wins any overlap, and the parts of a name outside every rule match are still masked.

### Redaction and restore (`RedactionSession`)

- Each distinct value gets a stable placeholder within the request: `[AADHAAR_1]`, `[PAN_1]`, `[UPI_2]`, `[ADDRESS_1]`, `[PERSON_1]`. The placeholder pattern is built from `PiiType`, and type names have at most seven letters. The same value always maps to the same placeholder, so the model can still reason about it. Values are compared in normalised form, so `+91 98765 43210` and `9876543210` share `[PHONE_1]`. Indexes go up to 999,999.
- **Spoofing guard.** Before detection, any text that already looks like a placeholder (`[PHONE_1]` typed by the caller) gets a zero-width space after `[`, so it can never be restored into someone else's real value.
- The placeholder-to-value map lives only in memory for the request. It is never logged or stored.
- `restore` replaces known placeholders; unknown ones are left alone. Tool-call arguments use `redactJson` and `restoreJson`: values are kept unescaped and go back escaped, so a password with a quote or a key with line breaks leaves the JSON valid.
- Counts per type are stored; values never are.

### Streaming restore (`StreamingRestorer`)

A placeholder can be split across chunks (`"... [AAD"` then `"HAAR_1] ..."`). The restorer holds back any tail starting at the last `[` that could still become a placeholder (pattern `\[[A-Z]{0,7}(?:_\d{0,6})?$`, shorter than the longest placeholder, `[AADHAAR_999999]` at 16 characters). Everything before it is restored and emitted. The hold-back is at most 15 characters, and it is flushed when the choice finishes or the stream ends. A jqwik property test checks that every way of splitting a text gives the same output.

### Output guard (`OutputGuard`, ADR-0016)

A policy can list up to 50 phrases its answers may never contain, such as a competitor or "guaranteed returns". Matching is whole-word and case-insensitive, on folded text, with up to four whitespace characters between the words of a phrase; longer phrases win; phrases are quoted. `MASK` replaces each phrase with `[REMOVED]` (not a placeholder, so restore leaves it); `REPLACE` swaps the whole answer for the policy's safe reply and sets `finish_reason: content_filter`.

The guard runs on the provider's answer after the cache store and before restore, and again on every cache hit, because keys with different policies share cache entries. In a stream, `StreamingOutputGuard` holds back the longest possible match plus one character of context; a randomised test checks that the result equals guarding the whole answer. Under `REPLACE` a stream ends at the phrase with the safe reply, and tokens are estimated. The outcome is in `x-prahari-output-guard` (complete answers and cache hits only), in `output_guard_action` and `output_guard_hits` on the request log, and in `prahari_output_guard_total{action}`. Tool-call arguments are not guarded.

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
2. **Settle.** Delete the reservation row; if it existed, subtract the hold. Always add the actual cost, even if the sweeper already released the hold. Actual cost may exceed the hold slightly; it is still recorded. If settle fails, the answer is still returned and the hold is left for the sweeper.
3. **Release.** Settle with zero on errors.
4. **Sweep.** Every 5 minutes, holds older than 15 minutes are released (crash safety). 15 minutes is well above the longest request (streams are cut at 5 minutes). Deleting the reservation row first makes settle and sweep mutually exclusive for the hold.

Limits are cached in memory for 30 seconds. Periods use the Asia/Kolkata calendar. Removing a limit keeps the period row and its spend, so removing and re-adding a limit cannot reset a budget. Rotating a key carries today's and this month's spend over to the new key. A real model with no row in `model_pricing` is charged a default price (USD 1.00 in / 5.00 out per million tokens) and counted in `prahari_unpriced_model_lookups_total`, so a missing price never makes calls free.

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

No row returned means rejected; a second query computes `Retry-After`. Buckets: `rpm:<key>`, `tpm:<key>` (charged `min(estimate, limit)`), `login:<ip>` (10/min), `login-fail:<email>` (5 failures/min, checked without charging and charged only on failure), `demo-ip:<ip>`, `demo-global` (120/min), `demo-real-calls` for the playground's daily real-provider quota, and for Ask Prahari `ask-search-ip:<ip>` (30/min), `ask-answer-ip:<ip>` (6/min), `ask-global` (300/min) and `ask-answers` (the daily answer quota).

## 8. Resilience (`RoutingService`)

### Error classification (`ProviderException`)

| Retryable (fall back) | Not retryable (return at once) |
|---|---|
| Connection failure, timeout (call, stream idle, stream maximum), 408, 429, 5xx, open circuit (skipped) | 400, 413, 422 and other 4xx not listed on the left |
| 401, 402, 403 (`upstream_auth_failed`) and 404 (`upstream_not_found`): these mean Prahari's provider key, billing or model name is wrong, not the caller's request | |
| Invalid JSON body (`bad_response`), invalid stream chunk (`bad_stream`), interrupted stream | |
| In-band `{"error":...}` event in a 200 stream: classified by its `code`/`status` when that is an HTTP status, otherwise retryable (`stream_error`) | |
| Any failure before the first stream chunk is forced retryable: nothing has reached the caller yet | |

A non-retryable error does not count against the circuit breaker: the provider is healthy, the request was wrong. It is returned with the provider's 4xx status (or 502) and a generic message; upstream text and provider names stay in logs and attempts. If every provider fails, the caller gets `all_providers_failed`: `502` when the last failure was a provider-configuration fault (401–404), otherwise `503` with `Retry-After` when the last provider sent one.

### Circuit breaker settings

One breaker per provider name: count-based window of 20 calls, minimum 5 calls, opens at 50% failures or 80% slow calls (slower than 20 s), stays open 15 s, then allows 2 trial calls. An open breaker is skipped without a network call and recorded as a `skipped` attempt.

### Timeouts

Connect timeout 3 s (shared JDK `HttpClient`). Non-streaming calls: 60 s for the whole call, including reading the body. Streaming calls: the stream is read on a separate virtual thread into a bounded queue (64 lines); the gateway waits at most 30 s between chunks (`prahari.timeouts.stream-idle`) and at most 5 minutes in total (`stream-max`), then fails with `timeout` or `stream_too_long`.

## 9. Observability

**Metrics** (Micrometer, exposed at `/actuator/prometheus` on the internal management port `MANAGEMENT_PORT`, default 9091, which is never published):

| Metric | Tags |
|---|---|
| `prahari_request_duration` (timer, histogram) | `model`, `status`, `cache` |
| `prahari_requests_total` | `model`, `status`, `cache`, `provider` |
| `prahari_stage_duration_ms` (summary, p50/p95/p99) | `stage` |
| `prahari_tokens_total` | `direction` (`prompt`, `completion`) |
| `prahari_redactions_total` | `type` |
| `prahari_output_guard_total` | `action` (`MASK`, `REPLACE`) |
| `prahari_pii_names_unavailable_total` | `status` (`OFF`, `LOADING`, `READY` when one call failed, `FAILED`) |
| `prahari_provider_failures_total` | `provider`, `reason` |
| `prahari_cost_inr_total`, `prahari_saved_inr_total` | `model` |
| `prahari_fallbacks_total` | `from`, `to` |
| `prahari_circuit_state` (gauge: 0 closed, 1 half-open, 2 open) | `provider` |
| `prahari_cache_errors_total` | `stage` (`lookup`) |
| `prahari_unpriced_model_lookups_total` | `provider`, `model` |
| `prahari_request_logs_dropped_total` | — |
| `prahari_request_logs_failed_total` | — |
| `prahari_request_log_queue_size` (gauge) | — |
| `prahari_live_events_dropped_total` | — |
| `prahari_live_subscribers` (gauge) | — |

**Request log.** `RequestLogWriter` puts entries in a bounded queue (10,000) and a virtual thread inserts them in batches of up to 200. A full queue drops entries and counts them. If a batch fails, rows are retried one by one, so one bad row does not lose the batch; NUL characters are stripped first (PostgreSQL rejects them). Errors are logged by class and SQLState only, never row values. The writer stops after the web server (`SmartLifecycle` phase `DEFAULT_PHASE - 4096`) and drains the queue, so requests finished during graceful shutdown are still logged.

**Live events.** `LiveEvents` pushes a content-free summary of each finished request (no prompt, response, key ID or prefix) to the tenant's open dashboards over SSE. Each subscriber has its own bounded queue (64 events) and virtual thread, so a slow browser only loses its own events (`prahari_live_events_dropped_total`) and never slows requests. The first event, `ready`, is sent on the request thread, so the response headers are committed before the virtual thread writes (Tomcat's header list is not thread-safe). At most 20 streams per tenant (more get `429`). A keep-alive comment every 25 s detects dead connections; streams time out after 10 minutes and the browser reconnects. All streams are closed before the web server's graceful shutdown.

**Logs.** The request ID is in the MDC. `LOG_FORMAT=ecs` switches to JSON. No prompt text or PII values are logged.

**Probes.** `/livez` and `/readyz` are public on the main port; readiness includes the database. All actuator endpoints (health details, info, Prometheus) live on the internal management port. Render's health check uses `/livez`, so a short database outage does not restart the instance and reload the embedding model.

## 10. Security model

- **Gateway callers** use API keys: `pk_live_` + 8-char lookup ID + 32-char secret. Only `HMAC-SHA-256(pepper, key)` is stored. Verification is a prefix lookup plus `MessageDigest.isEqual`. The full key is shown once at creation.
- **Gateway key cache.** Verified keys are cached for 15 s. Revoking a key or changing a policy evicts the cache at once on this instance (and again after the transaction commits); other instances catch up within 15 s.
- **Dashboard users** get a JWT (HS256, 8 h) in an `httpOnly`, `SameSite=Strict` cookie (`Secure` behind HTTPS). The token carries a token version (`tv`); every request checks it against `users.token_version` and reads the user's current role and tenant from the database (cached 10 s). Logout and a password change bump the version, so every copy of the cookie stops working. Tokens without a version are rejected.
- **CSRF.** Every state-changing call under `/api/v1`, **including login and demo sign-in**, needs a CSRF token (Spring Security SPA mode: `XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). `/v1/**` uses no cookies, and `/api/v1/demo/**` and `/api/v1/ask/**` are public and sessionless (no cookie authority to abuse), so CSRF is not applied there. With the demo off, only the demo scenarios stay exempt.
- **Roles.** `VIEWER` (the public demo login) can read but not write; write endpoints require `OWNER` or `ADMIN`.
- **Demo switch.** `PRAHARI_DEMO_ENABLED=false` makes the demo sign-in and the scenarios answer 404 and rejects demo sessions issued earlier. `/api/v1/demo/models` and the Playground stay for signed-in users, because the dashboard needs them; the Playground then needs the CSRF token. The public `GET /api/v1/auth/options` returns `{demoEnabled}`, so the sign-in page can hide the demo button; the wake-up banner also pings it.
- **Built-in keys.** The names `demo-support-bot` and `docs-bot` are reserved (409). The key Prahari uses under each name can be rotated but not revoked (409); `TenantBootstrap.builtInKeyId` finds the replacement after a rotation. A key from an earlier version that only shares the name can be revoked.
- **Tenant isolation.** Every admin query filters by the tenant ID from the session; nothing takes a tenant ID from the client.
- **Login protection.** 10 attempts per minute per IP and 5 failed attempts per minute per account (across all IPs); constant-time path for unknown emails.
- **Client IP.** Spring's forwarded-header support is off. `ClientIpResolver` takes the n-th `X-Forwarded-For` entry from the right (n = `prahari.network.trusted-proxy-hops`, default 1), so a client cannot spoof its IP by adding entries on the left. The value must match the real number of proxies: through Vercel's rewrite the live chain is `client, Vercel, Cloudflare, Render`, so production uses 4. A value that points at a proxy either makes every visitor share one bucket (a fixed proxy address) or gives every request a fresh one (a proxy pool such as Cloudflare's). The admin-only `GET /api/v1/network-check` echoes the caller's own forwarding headers and the resolved IP, so the value is set from evidence (see [DEPLOYMENT.md](DEPLOYMENT.md)).
- **Input limits.** Body size (1 MB) and message count (200). `/v1/**` checks its own bodies. `BodyLimitFilter` checks every other path before security and JSON parsing, because the demo, Ask Prahari and sign-in endpoints are public. `max_tokens` and `max_completion_tokens` must be positive integers.
- **Readable content only.** A message's `content` must be a string, null or an array of objects whose `text` is a string. Any other shape gets a 400, because Prahari could not mask it. Text fields (`content`, `text`, `refusal`, `reasoning`, `reasoning_content`, `summary`, `thinking`) are redacted at any depth, whatever a part's `type` says. Images, audio and files are not scanned.
- **Secrets** come only from environment variables; `.env` is git-ignored. At start-up `SecretsCheck` rejects a missing, published-default, `change-me`, shorter-than-32-byte, or reused (JWT secret equal to pepper) secret: it stops the app in production (`PRAHARI_SECURE_COOKIES=true`) and warns locally.
- **Error messages** never echo upstream provider text, SQL or row values; the database driver's server-detail logging is off.
- **Privacy by default.** Cache and logs hold redacted text; content is stored in logs only when the policy's `store_content` is on.

## 11. Failure modes

| Failure | Behaviour |
|---|---|
| Database down | Authentication of uncached keys, rate limiting and budgets fail; requests return `500 internal_error` in the OpenAI envelope with an `x-prahari-request-id` header (errors during key lookup, which runs before the pipeline, are rendered by `GatewayExceptionHandler`'s catch-all). A failed cache lookup alone is skipped and the request continues upstream. `/readyz` reports not-ready because readiness includes the database (Render checks `/livez`, so it does not restart the instance). Keys verified in the last 15 s still authenticate, but later stages need the database. |
| One provider down | Retryable errors fall back to the next provider; after enough failures the circuit opens and the provider is skipped for 15 s. |
| All providers down | `503 all_providers_failed` (or `502` if the failures point to Prahari's provider configuration), budget hold released. |
| Provider fails or stalls mid-stream | After 30 s without a chunk (or 5 minutes in total) the stream fails. In-band SSE error event, then `[DONE]`; no fallback (the caller already has partial output). Logged as 502; estimated tokens charged. |
| Client disconnects mid-stream | Upstream stream closed; logged as `499 client_disconnected`; generated tokens charged. |
| Crash with an open budget hold | The `budget_reservations` row remains; the sweeper releases it after 15 minutes. |
| Request-log queue full | Entries dropped and counted in `prahari_request_logs_dropped_total`; requests are not slowed. |
| Crash with queued logs | Queued entries are lost (accepted trade-off, ADR-0012). |
| Cache write fails | Logged as a warning; the response is still returned. |
| Embedding model missing at start | Falls back to hashing embeddings and logs a warning. Vectors are tagged by model, so hashing vectors are never compared with MiniLM vectors. |
| Embedder overloaded | Inference runs on 1–2 platform threads with a bounded queue (256) and a 10 s timeout; when full, the lookup fails fast and the request skips the cache. |
| Name model missing, loading, overloaded or failed | Only policies with `PERSON` are affected: they get `503 pii_detector_unavailable` with `Retry-After: 15` and nothing is sent upstream (fail closed, ADR-0015). Other policies never call the model. |
| Many dashboards open, or a stalled browser | Per-subscriber bounded queues drop that subscriber's events only; the 21st stream for a tenant gets `429`. |

## 12. Ask Prahari (docs assistant)

Ask Prahari answers questions about Prahari from its own documentation (ADR-0014). On the site it is named **Juno**. It opens as a panel on the right of the public pages (landing, demo, user guide, docs), full screen on phones, from an **Ask Juno about Prahari** button in the header (from the `lg` width up), an **Ask Juno** button in the bottom navigation dock (below the `lg` width), or Cmd/Ctrl+K. It never opens by itself, and its code and first API call load only when a visitor opens it. The panel is a short chat: each question is answered on its own, as a written answer with numbered citations when a model is configured, or as the matching sections when it is not (the panel picks this from `/api/v1/ask/status`; visitors never choose a mode). Closing the panel (Escape, the close button or Cmd/Ctrl+K) ends the conversation, and **New chat** clears it while open. The sign-in page and the dashboard do not have it: no button and no shortcut.

**Corpus.** `scripts/build-docs-bundle.py` splits the README, the user guide (`frontend/src/content/user-guide.md`), `docs/` (without `PLAN.md`), the ADRs, `learnings/`, `evals/README.md` and the PaySetu README into chunks of at most 160 words that never cross a heading. Each chunk carries its file, heading path and GitHub anchor. The output, `backend/src/main/resources/ask/docs-chunks.jsonl`, ships in the jar; CI fails when it is out of date.

**Index.** `DocsIndex` builds a Lucene BM25 index in memory at start-up (English analyzer; section path and body as separate fields). A background virtual thread then loads the chunk vectors from `doc_embeddings`, embeds only chunks whose text changed (MiniLM, the cache's model), stores them and deletes unused rows. Keyword search works at once; a chunk joins the vector search when its vector arrives.

**Search.** `DocsSearch` takes the top 50 chunks by BM25 and the top 50 by cosine similarity (exhaustive scan) and fuses them by reciprocal rank (`1 / (60 + rank)` from each list). Results keep one chunk per section. If the embedder is busy, a search uses keywords only. When MiniLM finds no chunk with a cosine similarity of at least 0.25, the question is marked off topic.

**Answers.** `AskService` sends the six best sections, numbered, and the question to `prahari.ask.model` (default `prahari/smart`) through `GatewayService.handle` with the demo tenant's `docs-bot` key (₹20 a day), at temperature 0. The instructions require a citation such as `[2]` for every statement and `NOT_IN_DOCS` when the sources do not answer. They also forbid naming screens, files or steps that the sources do not name. Citations written as `【2】` are accepted and shown as `[2]`; code is never read as citations. Citation numbers outside the source list are removed, an answer with no valid citation is not shown, and `NOT_IN_DOCS` in any spelling is a refusal.

**No dead ends.** Without a written answer the response still lists the sources, with a reason: `NOT_IN_DOCS`, `OFF_TOPIC` (the model is not called), `ANSWERS_OFF` (no real provider behind the alias), `QUOTA` (`prahari.ask.answers-per-day`, default 200), `UNCITED` or `UNAVAILABLE` (the gateway refused or failed the call).

| Endpoint | Limit | Returns |
|---|---|---|
| `GET /api/v1/ask/status` | none | `{chunks, embedded, answers}` |
| `POST /api/v1/ask/search` `{question}` | 30/min per IP | `{question, sources, onTopic, byMeaning}`, up to 8 sources |
| `POST /api/v1/ask` `{question}` | 6/min per IP, plus the daily quota | `{question, answer, cited, reason, sources, trace}`; `trace` holds the gateway request ID, cache outcome, provider and latency |

All three are public and share a global 300/min bucket. Questions are 1 to 300 characters and travel in the body, never the URL, because a question can hold personal data and URLs end up in proxy logs. An admin can rotate the `docs-bot` key but not revoke it (409); answers use the replacement at once. If the key is missing from the database, answers fall back to sources (`UNAVAILABLE`) until a restart recreates it. Retrieval quality is measured in `evals/results/ask-eval.md`.
