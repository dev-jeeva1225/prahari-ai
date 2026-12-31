# 04 · Low-level design (LLD)

> This file goes class by class and algorithm by algorithm. It assumes the HLD
> ([03-high-level-design.md](03-high-level-design.md)). Every class, method, constant and SQL
> statement named here exists as of PR #72 (the deployed version). Line numbers are avoided on purpose;
> search for the class and method name instead.
>
> Path shorthand: `…/prahari/` = `backend/src/main/java/ai/prahari/`.

## Contents

1. [Package map and dependency rules](#1-package-map-and-dependency-rules)
2. [Package-by-package walkthrough](#2-package-by-package-walkthrough)
3. [Class diagrams](#3-class-diagrams)
4. [Algorithms](#4-algorithms)
5. [Database schema, table by table](#5-database-schema-table-by-table)
6. [API reference and error envelopes](#6-api-reference-and-error-envelopes)
7. [Configuration that matters](#7-configuration-that-matters)
8. [Frontend LLD](#8-frontend-lld)
9. [The PaySetu chatbot's server function](#9-the-paysetu-chatbots-server-function)
10. [Testing strategy and CI](#10-testing-strategy-and-ci)
11. [Guided exercise: trace one request through the code](#11-guided-exercise-trace-one-request-through-the-code)

---

## 1. Package map and dependency rules

```text
ai.prahari
├── PrahariGatewayApplication   entry point, @EnableScheduling, Clock bean
├── gateway/                    the pipeline (GatewayService) and its request state
│   └── web/                    /v1 controller, OpenAI error envelope, SSE writer
├── tenancy/                    API keys, policies, tenant bootstrap
├── ratelimit/                  Postgres token bucket
├── pii/                        detection, checksums, redaction, streaming restore (no Spring)
├── cache/                      keys, exact + semantic lookup, entity and content guards
├── guard/                      output guard: banned phrases in answers (ADR-0016)
├── embedding/                  ONNX MiniLM and hashing embedders
├── budget/                     reserve/settle budgets, pricing
├── provider/                   adapters, simulated provider, routing + circuit breakers
├── observability/              request-log writer, live events, maintenance jobs
├── admin/                      dashboard API, audit; admin/auth: login, JWT, security
├── demo/                       public demo scenarios and playground
├── ask/                        Ask Prahari: docs search and cited answers
└── common/                     config properties, errors, IDs, JSON helpers, IP resolver, secrets check
```

Rules enforced by `backend/src/test/java/ai/prahari/arch/ArchitectureTest.java` (ArchUnit):

| Rule | Why |
|---|---|
| `pii..` must not depend on `org.springframework..` or `jakarta..` | Pure logic, easy to test and reason about |
| `cache.EntityFingerprint` and `cache.ContentGuard` must be framework-free | Same reason |
| `gateway..` must not use classes ending in `Repository` | The public path goes through services |
| Core packages (`gateway`, `pii`, `cache`, `provider`, `budget`, `ratelimit`) must not depend on `admin..`, `demo..` or `ask..` | Dependencies point inward |

### Key takeaways

- One package per concern; dependencies point from the edges (admin, demo, ask, web) to the core.
- The two riskiest algorithms (PII, entity guard) are pure Java by rule.

---

## 2. Package-by-package walkthrough

### 2.1 `gateway` and `gateway.web`

| Class | Responsibility |
|---|---|
| `web/ChatCompletionsController` | `POST /v1/chat/completions` and `GET /v1/models`. Creates the request ID (`Ids.newRequestId()`), puts it in the MDC and the `x-prahari-request-id` header, authenticates the `Bearer` key **before** reading the body (`ctx.time("auth", ...)`), reads at most `maxRequestBytes + 1` bytes (`readBody`, 413 `request_too_large`), parses JSON (400 if not an object), reads `x-prahari-cache-control`, `x-prahari-pii-mode` and `x-prahari-show-redacted` into `ClientOptions`, calls `GatewayService.handle` with a `ServletStreamSink`, and writes the JSON result with the gateway headers. |
| `web/GatewayExceptionHandler` | `@RestControllerAdvice` for `ChatCompletionsController` only. Turns `GatewayException` into `{"error":{message,type,param,code}}`, adds `Retry-After` when set. `param` is filled only for `InvalidParameterException`. |
| `web/ServletStreamSink` | `StreamSink` over the servlet response. `begin` sets 200, `text/event-stream`, `Cache-Control: no-cache`, `X-Accel-Buffering: no` (tells nginx not to buffer), the gateway headers, and flushes. `chunk` writes `data: <json>\n\n` and flushes. `error` writes an error envelope as a data line. `done` writes `data: [DONE]`. Any `IOException` becomes `ClientDisconnectedException`. |
| `GatewayService` | The pipeline (section 4 and section 11). |
| `GatewayContext` | Mutable state for one request: request ID, start time, `stageMillis`, `attempts`, `Overrides`, principal, PII mode, alias, stream flags, request JSON, `RedactionSession`, cache keys and lookup, budget reservation, provider, upstream model, usage, cost, savings, redacted prompt/response, error code, HTTP status, `committed`. `time(stage, work)` adds elapsed milliseconds to `stageMillis`. `cacheOutcome()` returns the lookup outcome in lowercase, or `bypass`. |
| `GatewayContext.Overrides` | Trusted, server-side-only options: a `FaultPlan`, a private `CircuitBreakerRegistry`, and `bypassRateLimit`. Used by the demo. `Overrides.NONE` for real traffic. |
| `ClientOptions` | Record `(noStore, piiMode, showRedacted)` from the three `x-prahari-*` request headers. |
| `GatewayResult` | Record `(body, headers)` for non-streaming answers. |
| `StreamSink` | Interface: `begin`, `chunk`, `error`, `done`. |
| `InvalidParameterException` | A 400 that names the bad parameter (used for `n`). |
| `ClientDisconnectedException` | The caller closed the connection during a stream. |

### 2.2 `tenancy`

| Class | Responsibility |
|---|---|
| `ApiKeyService` | `issue`: builds `pk_live_` + 8 random base-62 characters (lookup id) + 32 random base-62 characters (secret) with `SecureRandom`; stores the first 16 characters as `prefix` and `HMAC-SHA-256(pepper, key)` as `key_hash`. `authenticate`: checks prefix and length (48 characters), hashes the presented key, returns a cached principal if present (Caffeine, 15 s, keyed by hash), else `findByPrefix`, `MessageDigest.isEqual` on the hashes, `usable()` (active, tenant active, not expired), loads the policy, caches, and updates `last_used_at` at most once a minute. `revoke` and `invalidateAll` evict cached principals now **and again after the transaction commits** (closes a race where a request re-caches the old state between eviction and commit). `principalFor` builds a principal without plaintext, for the demo. |
| `ApiKeyRepository` | SQL for `api_keys` joined with `tenants` (so a suspended tenant's keys stop working). `touchLastUsed` writes at most once a minute per key. |
| `ApiKeyPrincipal` | Record `(keyId, tenantId, keyPrefix, keyName, policy)`. |
| `Policy` | Record with `PiiMode { REDACT, BLOCK, ALLOW }`, PII types, cache flags, threshold, TTL, allowed models (empty = all), rpm, tpm, `storeContent`, `customTerms` (the deny-list, never null), `outputRules` (banned answer phrases, never null; `OutputRules.NONE` when off). A 14-argument constructor keeps older callers without an output guard. |
| `PolicyRepository` | SQL for `policies`, including PostgreSQL array literals (`toPgArray`). |
| `TenantBootstrap` | `ApplicationRunner`. Idempotently creates the `demo` tenant ("Demo Fintech Co."), its `default` policy (REDACT every standard type, so not `SECRET` or `PERSON`, cache + semantic on, 0.90, 24 h, all models, 120 rpm, 200,000 tpm, `storeContent=false`), the `demo-support-bot` key with ₹50/day and ₹500/month, the `docs-bot` key with ₹20/day and ₹200/month, and the `viewer@demo.prahari` VIEWER user (password hash `!disabled`, never used). Creates or updates the OWNER from `PRAHARI_ADMIN_EMAIL`/`PRAHARI_ADMIN_PASSWORD` (≥ 12 characters); a changed password bumps `token_version`, signing out old sessions. Prints the demo key once only if `PRAHARI_PRINT_DEV_KEY=true`. `isBuiltInKeyName` reserves `demo-support-bot` and `docs-bot`; if older duplicates exist, start-up takes the oldest active key. `builtInKeyId(name)` returns the key Prahari uses now: the start-up key, or its replacement after a rotation. |

### 2.3 `ratelimit`

`RateLimiter` has `tryAcquire(bucketKey, perMinute, cost)` (capacity = perMinute, rate =
perMinute/60 per second), a general `tryAcquire(key, capacity, ratePerSecond, cost)`, and
`peek(key, perMinute)` that checks without taking. It returns `Optional.empty()` when allowed,
or the wait time. Bucket keys used in the code:

| Key | Who | Limit |
|---|---|---|
| `rpm:<keyId>` | `GatewayService.enforceRateLimits` | policy `rpm_limit`, cost 1 |
| `tpm:<keyId>` | same | policy `tpm_limit`, cost = min(estimate, limit) |
| `login:<ip>` | `AuthController.login` | 10/min |
| `login-fail:<email>` | same (charged only on failure, checked with `peek`) | 5/min |
| `demo-ip:<ip>` | `DemoController.limit` | 6/min for scenarios, 20/min for playground |
| `demo-global` | same (checked when the per-IP bucket allows) | 120/min |
| `demo-real-calls` | `DemoScenarios.playground` for real-model aliases | `realCallsPerDay`, refilling over 24 h |
| `ask-search-ip:<ip>` | `AskController.search` | 30/min |
| `ask-answer-ip:<ip>` | `AskController.answer` | 6/min |
| `ask-global` | both (checked when the per-IP bucket allows) | 300/min |
| `ask-answers` | `AskService.answer` | `answersPerDay`, refilling over 24 h |

### 2.4 `pii`

| Class | Responsibility |
|---|---|
| `PiiType` | Enum `EMAIL, ACCOUNT, AADHAAR, PAN, CARD, UPI, IFSC, PHONE, ADDRESS, CUSTOM, SECRET, PERSON`. Order breaks ties between same-length overlapping matches. Names have at most seven letters (the streaming hold-back depends on it). `STANDARD` = every type except the opt-in `SECRET` and `PERSON`: what a new policy masks, used to decide whether a policy is full and what stored text is scrubbed of. |
| `PiiDetector` | `detect(text, enabled[, customTerms[, names]])` → non-overlapping `Match(type, start, end, value)` list. Runs every `Detector` in `BUILT_IN` whose type is enabled, plus a `CustomTermsDetector` for the policy's terms, then resolves overlaps; when `PERSON` is enabled, `NameDetector`'s names are added last, keeping only the parts outside every rule match. Ten regex rules (two for Aadhaar: checksum-valid, and labelled by the word *Aadhaar* or *UIDAI* with no checksum, 12 or 16 digits; two for PAN: GSTIN and plain PAN; one labelled bank account rule) , `AddressDetector` and `SecretDetector`. Aadhaar, card and phone matches inside a UUID are dropped. A rule may report one regex group as the value, so the label is not masked. Runs on a same-length **folded** copy of the text. |
| `Detector` | Package-private interface: `type()` and `find(folded, original, out)`. Adding a type = a `PiiType` value, a detector and a registry entry. |
| `RegexDetector` | Record `(type, pattern, validator, group)`: a pattern for the shape plus a validator such as a checksum. |
| `AddressDetector` | Finds addresses that end in a 6-digit PIN code by walking back over short segments to the earliest address word or numbered unit (algorithm in §4.1). |
| `CustomTermsDetector` | Whole-word, case-insensitive match of a policy's deny-list, longest first, terms quoted; compiled patterns cached per term list (a JDK map, emptied at 256 lists). |
| `SecretDetector` | Finds credentials by shape (JWT, PEM key, vendor prefix, `Authorization` header, URL password) or by a label next to the value. Runs only when the policy includes `SECRET`. ADR-0017. |
| `MaskCli` | Command line over `RedactionSession`, with no server or library; `benchmark/mask` and the benchmark adapter use it. |
| `NameFinder` | Interface: `status()` (`OFF`, `LOADING`, `READY`, `FAILED`) and `find(text)` → `Span(start, end)` list. `NameFinder.OFF` always throws. ADR-0015. |
| `NameDetector` | Record wrapping a `NameFinder`; reports its spans as `PERSON` matches. Reads the folded text, reports the original value. |
| `OnnxNameModel` | distilbert-NER int8 on ONNX Runtime. `open(dir)` loads `model_int8.onnx`, `tokenizer.json` and `config.json` (person classes read from `id2label`). `find` truecases all-lowercase text, cuts it into pieces of ≤ 1,000 characters at whitespace (`NameSpans.chunks`), splits any piece over 512 tokens again, labels each word by its first sub-token, converts code-point offsets to UTF-16 (`codePointToUtf16`). Inference on a `NativeCallPool` (1 thread, 64 queued, 10 s per piece); 20 s deadline per `find`. |
| `NameSpans` | Plain-Java helpers, unit-tested without a model: `truecase`, `chunks`, and `spans`, which joins name words separated by spaces, tabs or dots (not line breaks) and trims honorifics, greetings, Hinglish particles, punctuation, `'s` and a final full stop (unless it ends an initial). Tuned on the dev set only. |
| `LoadingNameFinder` | The server's finder. `load(opener)` opens the model, runs one warm-up call, then `READY`, or `FAILED` on any exception or error (closing what it opened). `find` throws `NameDetectionUnavailableException` until ready and turns any failure into one (fail closed); caches results by SHA-256 of the text (Caffeine, 4,096 entries, 30 min), running the model outside the cache's lock so a virtual thread never pins its carrier. |
| `NameDetectionUnavailableException` | Carries the finder's status; the gateway maps it to `503 pii_detector_unavailable`. |
| `Checksums` | `verhoeffValid`, `verhoeffCheckDigit` (used to make test data), `luhnValid`, `gstinCheckChar`, `gstinValid`. |
| `RedactionSession` | Per-request state: value → placeholder and placeholder → value maps, per-type counters. `redact`, `restore`, `counts`, `totalCount`, `hasRedactions`, `streamingRestorer`, and `redactJson`, `restoreJson`, `jsonStreamingRestorer` for tool-call arguments (values unescaped by `JsonText` on the way in, escaped on the way out). Constants: `PLACEHOLDER` regex, `MAX_PLACEHOLDER_LENGTH = 16`. |
| `StreamingRestorer` | `push(chunk)` returns text that is safe to emit; `flush()` returns the rest. |

### 2.4b `guard` (ADR-0016)

| Class | Responsibility |
|---|---|
| `OutputRules` | Record `(bannedTerms, action, replacement)`; `Action { MASK, REPLACE }`; `MASK = "[REMOVED]"` (not a placeholder, so restore ignores it); `replacementText()` falls back to a short default. |
| `OutputGuard` | `of(terms)` compiles one pattern per phrase list (Caffeine, 256 lists): phrases folded, lowercased, quoted, words joined by `\s{1,4}`, whole-word look-arounds, longest first. `maxMatchLength()` bounds a match. `apply(rules, text)` → `Result(text, hits, replaced)` for a complete answer; `streaming(rules)` → a `StreamingOutputGuard`, or null when there are no phrases. |
| `StreamingOutputGuard` | `push(chunk)` / `flush()` like `StreamingRestorer`. Holds back `maxMatchLength()` + 1 characters (never splitting a surrogate pair) and keeps the last emitted character as look-behind context via a transparent-bounds region, so any split gives the same result as `apply`. Under `REPLACE`, emits the text before the first phrase, then nothing; `tripped()` tells the gateway to end the stream. |

The gateway runs the guard after `maybeStore` and before restore, on provider answers and on every cache hit (keys with different policies share cache entries). It records `GatewayContext.outputGuardAction` and `outputGuardHits`, which go to the `x-prahari-output-guard` header (complete answers and cache hits, not live streams), the request log columns `output_guard_action` and `output_guard_hits` (V8), and `prahari_output_guard_total{action}`.

### 2.5 `cache`

| Class | Responsibility |
|---|---|
| `CacheKeys` | `of(alias, request, mapper)` → `Keys(scopeHash, exactHash, finalUserMessage)`. `ineligibilityReason(request, maxTemperature)`. `normalize`, `sha256`. |
| `ResponseCache` | `lookup(tenantId, policy, keys)` → `Lookup(outcome, completion, similarity, embedding, fingerprint, blockedPrompt, matchedPrompt)`. `store(...)`. `purge(tenantId, keyId)`. `Outcome { EXACT, SEMANTIC, MISS, GUARD_BLOCKED, BYPASS }`. Checks up to `CANDIDATES = 5`. |
| `CacheRepository` | SQL: `findExact`, `findNearest` (pgvector + optional iterative scan), `insert` (upsert on `(tenant_id, exact_hash)`), `recordHit`, `purge`, `deleteExpired`. Vectors are sent as text literals cast with `::vector`. |
| `EntityFingerprint` | `of(text)` → canonical string of meaning-bearing details. |
| `ContentGuard` | `conflicts(newPrompt, cachedPrompt, cachedResponse)`: swapped-modifier and echoed-name checks. |
| `CachedCompletion` | Record `(content, finishReason, promptTokens, completionTokens, upstreamModel)`, stored as JSONB. One entry serves both streaming and non-streaming callers. |

### 2.6 `embedding`

| Class | Responsibility |
|---|---|
| `EmbeddingProvider` | Interface: `DIMENSIONS = 384`, `name()`, `embed(text)`, `truncates(text)` (default false). |
| `LocalOnnxEmbeddingProvider` | all-MiniLM-L6-v2 on ONNX Runtime directly. `name()` = `local-minilm`. Loads `model.onnx` and `tokenizer.json` from `PRAHARI_EMBEDDING_MODEL_DIR` (fails if missing, so `EmbeddingConfig` falls back to hashing). Session created from the file path with one intra-op thread, no CPU arena and no memory-pattern cache; mean pooling over the attention mask in plain Java (`meanPool`). Runs inference on a `NativeCallPool` of 1–2 **platform** threads with a bounded queue of 256 (fail fast when full) and a 10 s timeout, because native calls would pin virtual threads. `truncates` counts tokens with an untruncated tokenizer (`MAX_TOKENS = 128`). Output is normalised to unit length. |
| `HashingEmbeddingProvider` | Lexical fallback and test embedder: CRC32 feature hashing of words and word pairs into 384 buckets, then normalised. `name()` = `hashing`. |
| `EmbeddingConfig` | Picks `local` (with a warm-up call) or falls back to `hashing` if loading fails. |

### 2.7 `budget`

| Class | Responsibility |
|---|---|
| `BudgetService` | `reserve`, `settle`, `release`, `setLimits`, `carryOverUsage`, `usage`, `limits` (Caffeine, 30 s), scheduled `releaseStaleReservations` (every 5 min, first after 1 min, holds older than `STALE_AFTER = 15 min`). Periods are IST calendar days and months. Records `Limits`, `Reservation` (`NONE` when the key has no budget), `PeriodUsage`. |
| `PricingService` | `costInr(provider, model, usage)` = (input price × prompt tokens + output price × completion tokens) / 1,000,000 × `inrPerUsd`, scale 6. Prices from `model_pricing` (latest `effective_from` not in the future), cached 5 min. Simulated providers share the `simulated` price rows; an unpriced simulated model costs 0. An unpriced **real** model is charged a default (USD 1.00 in / 5.00 out per million), counted in `prahari_unpriced_model_lookups_total` and logged once, so budgets can never be bypassed by a missing price. |

### 2.8 `provider`

| Class | Responsibility |
|---|---|
| `LlmProvider` | Interface: `name()`, `chat(body, options)`, `stream(body, options)`. |
| `OpenAiCompatibleProvider` | One adapter for any OpenAI-style API. Posts to `<baseUrl>/chat/completions` with the JDK `HttpClient` (HTTP/1.1, 3 s connect timeout, virtual-thread executor). Non-streaming: `ofString` body handler, so the deadline covers headers and body. Streaming: forces `stream: true` and `stream_options.include_usage: true`, reads lines on a reader virtual thread into a bounded queue (64), and `next()` polls with the idle and total deadlines. Parses `data:` lines, `[DONE]`, usage, and in-band `{"error":...}` events. Upstream error text stays in the exception message, never in caller responses. |
| `SimulatedProvider` | In-process fake: base latency (700 ms primary, 450 ms fallback, ±20% jitter), per-token delay when streaming, canned answers keyed on words in the prompt, echoes placeholders, reports usage, honours `FaultPlan`. |
| `ProviderRegistry` | Builds providers from `prahari.providers` (skips enabled providers with no key) and alias chains from `prahari.routes`. If a chain has any real provider available and was not all-simulated in config, simulated providers are removed from it: real traffic never falls back to fake answers. Aliases with no available provider are hidden. |
| `RoutingService` | `chat` and `stream` over `execute`: walks the chain, one circuit breaker per provider, classifies failures, records `Attempt`s. Builds the breaker registry (`newBreakerRegistry`) and the `prahari_circuit_state` gauge. `StreamOutcome` tells the breaker how a started stream ended. |
| `ProviderException` | Status, `retryable`, `reason`, `retryAfter`. Factories: `fromStatus`, `timeout`, `connection`, `circuitOpen`, `asRetryable`. |
| `CallOptions` | `(timeout, faultPlan, streamIdleTimeout, maxStreamDuration)`. |
| `FaultPlan` | `(failingProviders, status)`; only the simulated provider honours it. |
| `Attempt` | `(provider, model, outcome, status, reason, latencyMs)`, outcome ∈ `success`, `failed`, `skipped`, `rejected`. |
| `Usage` | `(promptTokens, completionTokens, estimated)`; `estimateTokens(text) = max(1, (len+3)/4)`, or 0 for empty text. |
| `ProviderResponse`, `ProviderStream` | Non-streaming result; pull-based stream (`next()` returns null at the end). |

### 2.9 `observability`

| Class | Responsibility |
|---|---|
| `RequestLogEntry` | One `request_logs` row as a record. |
| `RequestLogWriter` | Bounded queue → batched inserts on a virtual thread (section 4.8). |
| `LiveEvent` | Content-free projection of a log entry: no prompt, no response, no key ID or prefix. |
| `LiveEvents` | Per-tenant SSE fan-out (section 4.9). |
| `TooManySubscribersException` | `ResponseStatusException` with 429. |
| `MaintenanceJobs` | Every 15 min (first after 2 min): delete expired cache rows, rate-limit buckets idle for a day, request logs older than `prahari.request-log-retention-days` (default 30), and demo-tenant logs older than `prahari.demo.retention-days` (7). Also deletes `audit_events` older than `prahari.audit-retention-days` (default 180). Hourly (`0 0 * * * *`): reset the demo key's `spent_inr` to 0. |

### 2.10 `admin` and `admin.auth`

| Class | Responsibility |
|---|---|
| `auth/SecurityConfig` | Stateless security chain: SPA CSRF with a cookie repository (`Secure` follows config, `SameSite=Strict`), CSRF ignored for `/v1/**`, `/api/v1/ask/**` and `/api/v1/demo/**` (only `/api/v1/demo/scenarios/**` when the demo is off), no basic/form login, `Referrer-Policy: no-referrer`, 401 entry point, `SessionCookieFilter` before the username/password filter, public paths (see section 6), everything else authenticated. BCrypt cost 12. |
| `auth/SessionCookieFilter` | Skips `/v1/`. Reads `prahari_session`, verifies the JWT, then loads the user's **current** state (`UserSessions.current`): must exist, tenant active, same tenant, same `token_version`. When the demo is off, it also refuses sessions of the demo viewer. Role and tenant come from the database, not the token. Sets `ROLE_<role>`. |
| `auth/JwtService` | HS256 JWT with issuer `prahari`, `sub` = user ID, claims `tid`, `email`, `role`, `tv` (token version), TTL from config (8 h). Tokens without `tv` are rejected. Secret must be ≥ 32 bytes. |
| `auth/UserSessions` | Caffeine cache (10 s) of `UserState`; `revokeAll` bumps `token_version`. |
| `auth/AuthController` | `login` (per-IP and per-account limits, constant-time BCrypt check with a dummy hash for unknown emails, `$2` prefix check so the viewer's `!disabled` hash can never match), `options` (is the demo on?), `demo` (viewer session, no password; 404 when the demo is off), `logout` (revokes all sessions except for the shared demo viewer), `me`, `csrf`. |
| `auth/AdminPrincipal` | `(userId, tenantId, email, role)`; `canWrite()` = role ≠ VIEWER. |
| `KeysController` | List, create, rotate, revoke, set budget, assign policy (section 6). |
| `PoliciesController` | List, create, update policies (update clears cached principals); refuses `PERSON` with 400 while name detection is `OFF` or `FAILED`; `GET /api/v1/pii/status`; purge cache; list audit events (latest 100). |
| `RequestsController` | Request list with keyset pagination, request detail, summary metrics, time series, live-event stream. |
| `NetworkCheckController` | `GET /api/v1/network-check` (OWNER or ADMIN). Echoes the caller's own forwarding headers (`X-Forwarded-For`, `CF-Connecting-IP`, ...; each capped at 300 characters), `remoteAddr`, `trustedProxyHops` and the `resolvedClientIp`. Used to pick `PRAHARI_TRUSTED_PROXY_HOPS` after deploying. |
| `AuditService` | Append-only `audit_events` writes and reads. |
| `AdminExceptionHandler` | RFC 9457 problem details for the admin package. Messages are fixed strings, never library exception text (which could leak SQL or values); bean-validation errors list `field: message` from the DTO annotations. `AccessDeniedException` → 403 "This account is read-only." |

### 2.11 `demo`

| Class | Responsibility |
|---|---|
| `DemoController` | `/api/v1/demo/**`. Public while `prahari.demo.enabled` is true (the default). When it is false, the scenarios answer 404 `demo_disabled`, and the model list and Playground need a signed-in user. Per-IP and global limits. Its own error body `{title, code}`. |
| `DemoScenarios` | Runs real requests through `GatewayService.handle` as the demo key, always with `bypassRateLimit` and `temperature: 0`, and returns a `Trace` of `Step`s (what the provider saw, what it replied, what the user saw, outcome, similarity, attempts, cost). The cache and PII scenarios use a fresh random system prompt per run ("Demo session <uuid>"), so step 1 is a real miss and visitors never share entries. The outage scenario injects a 503 for `simulated-primary` and uses a private breaker registry. The playground shares one cache scope across visitors, so it never shows another visitor's prompt text. |

### 2.12 `ask`

| Class | Responsibility |
|---|---|
| `DocChunk`, `DocsCorpus` | One chunk (file, title, headings, GitHub anchor, Markdown) and the list read from `ask/docs-chunks.jsonl` on the classpath. `embeddingText()` is the section path followed by the plain text, so the headings are inside MiniLM's 128 tokens. |
| `LexicalIndex` | Lucene `ByteBuffersDirectory` with `EnglishAnalyzer`; fields `section` (title and headings) and `body` (plain text). A question becomes two `QueryBuilder` boolean queries of SHOULD clauses, one per field; BM25 ranks. |
| `VectorIndex` | `AtomicReferenceArray<float[]>`, filled in the background; exhaustive dot-product search over unit vectors. |
| `DocsSearch` | Fuses the top 50 of each ranking by reciprocal rank (K = 60), optionally one chunk per section; reports the best cosine similarity and `onTopic` (MiniLM only, threshold 0.25). Falls back to keywords when the embedder throws. `embedAll` builds a fully embedded search for tests and the eval. |
| `DocsIndex` | `@Component` when `prahari.ask.enabled`. Builds the indexes at construction; on `ApplicationReadyEvent` a virtual thread loads stored vectors, embeds the missing ones (three gentle retries when the embedder queue is full), stores them and deletes unused rows. `status()` = chunks and embedded count. |
| `DocEmbeddingRepository` | `doc_embeddings` load, insert (`ON CONFLICT DO NOTHING`) and delete, with vectors as `::vector` text literals. |
| `AskService` | `search` (8 sections) and `answer` (6 sections): off-topic check, `ProviderRegistry.hasRealProvider`, the `ask-answers` daily bucket, then `GatewayService.handle` as the `docs-bot` key with `Overrides.NONE` (normal rate limits apply). It finds its key with `TenantBootstrap.builtInKeyId`: the start-up key, or its replacement after a rotation. With no active `docs-bot` key it answers `UNAVAILABLE`. `interpret` leaves code untouched, accepts `[n]` and `【n】`, validates citations (dropping a citation also drops the spaces before it) and turns a reply that starts with `NOT_IN_DOCS` (any spelling) or has no valid citation into a reason. |
| `AskController` | `GET /api/v1/ask/status`, `POST /api/v1/ask/search`, `POST /api/v1/ask`; public, per-IP and global limits, `{title, code}` errors like the demo. |
| `Excerpts`, `Markdown` | Plain-text excerpt of about 280 characters starting near the first question word; Markdown to plain text for indexing. |

### 2.13 `common`

| Class | Responsibility |
|---|---|
| `PrahariProperties` | Typed `prahari.*` configuration (records `Security`, `Cache`, `Embedding`, `Pii`/`Names`, `ProviderSettings`, `RouteTarget`, `Demo`, `Ask`, `Bootstrap`). |
| `GatewayException` | `(status, type, code, message, retryAfter)` with factories `invalidRequest`, `unauthorized`, `forbidden`, `rateLimited`, `budgetExhausted`, `serviceUnavailable`. |
| `NativeCallPool` | Plain Java. Runs native (ONNX, tokenizer) work on a few platform threads with a bounded queue and a timeout, so virtual threads never pin a carrier; fails fast with `NativeCallException` when busy, timed out or interrupted. Used by both ONNX models. |
| `NameDetectionConfig` | `NameFinder` bean: `NameFinder.OFF` unless `prahari.pii.names.enabled`, else a `LoadingNameFinder` that a platform thread loads on `ApplicationReadyEvent`. |
| `Ids` | UUIDv7 (`uuid-creator`), and `newRequestId()` = `req_` + 32 hex characters. |
| `Json` | Null-safe readers for Jackson nodes. |
| `ClientIpResolver` | The n-th `X-Forwarded-For` entry from the right (n = `trustedProxyHops()`, default 1, 4 in production: client, Vercel, Cloudflare, Render), validated; else the TCP peer. Spring's forwarded-header support is disabled (`server.forward-headers-strategy: none`) because it trusts the leftmost, client-controlled entry. |
| `SecretsCheck` | At start-up, lists problems with the JWT secret and pepper (missing, published default, contains `change-me`, < 32 bytes, equal to each other). Throws in production (`secure-cookies=true`), warns otherwise. |

### Key takeaways

- `GatewayService` orchestrates; each stage's logic lives in its own package.
- Classes that could leak data (`LiveEvent`, error handlers, `RequestLogWriter`) are written to carry only safe fields.

---

## 3. Class diagrams

### 3.1 Gateway pipeline

```mermaid
classDiagram
  class ChatCompletionsController {
    +chatCompletions(request, authorization, cacheControl, piiMode, showRedacted, response)
    +models(authorization) ObjectNode
    -readBody(request) bytes
    -parse(raw) ObjectNode
  }
  class GatewayService {
    +handle(ctx, apiKey, principal, body, client, sink) GatewayResult
    -validate(ctx, body)
    -enforceRateLimits(ctx)
    -redact(ctx, client)
    -lookupCache(ctx, client)
    -reserveBudget(ctx)
    -serveFromCache(ctx, sink) GatewayResult
    -callNonStreaming(ctx) GatewayResult
    -callStreaming(ctx, sink) GatewayResult
    -settle(ctx)
    -maybeStore(ctx, content, finishReason, toolCalls, choices)
    -guardReply(ctx, text) OutputGuard.Result
    -finish(ctx)
    ~headers(ctx) Map
  }
  class GatewayContext {
    +requestId String
    +stageMillis Map
    +attempts List~Attempt~
    +overrides Overrides
    +committed boolean
    +time(stage, work)
    +cacheOutcome() String
  }
  class StreamSink {
    <<interface>>
    +begin(headers)
    +chunk(chunk)
    +error(type, code, message)
    +done()
  }
  class ServletStreamSink
  class GatewayResult {
    <<record>>
    body ObjectNode
    headers Map
  }
  class ClientOptions {
    <<record>>
    noStore boolean
    piiMode PiiMode
    showRedacted boolean
  }
  ChatCompletionsController --> ApiKeyService : authenticate
  ChatCompletionsController --> GatewayService : handle
  ChatCompletionsController ..> ServletStreamSink : creates
  ServletStreamSink ..|> StreamSink
  GatewayService --> GatewayContext : mutates
  GatewayService --> RateLimiter
  GatewayService --> RedactionSession
  GatewayService --> ResponseCache
  GatewayService --> BudgetService
  GatewayService --> PricingService
  GatewayService --> RoutingService
  GatewayService --> RequestLogWriter
  GatewayService --> LiveEvents
  GatewayService ..> GatewayResult : returns
  GatewayService ..> ClientOptions : reads
```

### 3.2 Cache

```mermaid
classDiagram
  class ResponseCache {
    -CANDIDATES int = 5
    +lookup(tenantId, policy, keys) Lookup
    +store(tenantId, apiKeyId, policy, alias, keys, lookup, completion)
    +purge(tenantId, apiKeyId) int
    ~usable(vector) boolean
  }
  class Lookup {
    <<record>>
    outcome Outcome
    completion CachedCompletion
    similarity Double
    embedding float[]
    fingerprint String
    blockedPrompt String
    matchedPrompt String
    +hit() boolean
  }
  class Outcome {
    <<enumeration>>
    EXACT
    SEMANTIC
    MISS
    GUARD_BLOCKED
    BYPASS
  }
  class CacheKeys {
    +of(alias, request, mapper)$ Keys
    +ineligibilityReason(request, maxTemperature)$ String
    ~normalize(s)$ String
  }
  class Keys {
    <<record>>
    scopeHash String
    exactHash String
    finalUserMessage String
  }
  class CacheRepository {
    +findExact(tenantId, exactHash, now) Optional
    +findNearest(tenantId, scopeHash, model, vector, now, limit) List
    +insert(...)
    +recordHit(id)
    +deleteExpired(now) int
  }
  class EntityFingerprint {
    +of(text)$ String
  }
  class ContentGuard {
    +conflicts(newPrompt, cachedPrompt, cachedResponse)$ boolean
  }
  class EmbeddingProvider {
    <<interface>>
    +name() String
    +embed(text) float[]
    +truncates(text) boolean
  }
  class CachedCompletion {
    <<record>>
    content String
    finishReason String
    promptTokens int
    completionTokens int
    upstreamModel String
  }
  ResponseCache --> CacheRepository
  ResponseCache --> EmbeddingProvider
  ResponseCache ..> EntityFingerprint
  ResponseCache ..> ContentGuard
  ResponseCache ..> Lookup
  Lookup --> Outcome
  Lookup --> CachedCompletion
  CacheKeys ..> Keys
  LocalOnnxEmbeddingProvider ..|> EmbeddingProvider
  HashingEmbeddingProvider ..|> EmbeddingProvider
```

### 3.3 PII

```mermaid
classDiagram
  class PiiType {
    <<enumeration>>
    EMAIL
    ACCOUNT
    AADHAAR
    PAN
    CARD
    UPI
    IFSC
    PHONE
    ADDRESS
    CUSTOM
    SECRET
    PERSON
    +STANDARD$ Set
  }
  class PiiDetector {
    -BUILT_IN List~Detector~$
    +detect(text, enabled)$ List~Match~
    +detect(text, enabled, customTerms)$ List~Match~
    +detect(text, enabled, customTerms, names)$ List~Match~
    ~fold(s)$ String
    ~digitsOnly(s)$ String
  }
  class Detector {
    <<interface>>
    +type() PiiType
    +find(folded, original, out)
  }
  class RegexDetector {
    <<record>>
  }
  class AddressDetector
  class CustomTermsDetector
  Detector <|.. RegexDetector
  Detector <|.. AddressDetector
  Detector <|.. CustomTermsDetector
  class NameFinder {
    <<interface>>
    +status() Status
    +find(text) List~Span~
  }
  class NameDetector {
    <<record>>
  }
  class OnnxNameModel
  class LoadingNameFinder
  Detector <|.. NameDetector
  NameDetector --> NameFinder
  NameFinder <|.. OnnxNameModel
  NameFinder <|.. LoadingNameFinder
  LoadingNameFinder o-- OnnxNameModel
  PiiDetector o-- Detector
  class Match {
    <<record>>
    type PiiType
    start int
    end int
    value String
  }
  class Checksums {
    +verhoeffValid(digits)$ boolean
    +verhoeffCheckDigit(payload)$ int
    +luhnValid(digits)$ boolean
    +gstinCheckChar(first14)$ char
    +gstinValid(gstin)$ boolean
  }
  class RedactionSession {
    +PLACEHOLDER Pattern
    +MAX_PLACEHOLDER_LENGTH int = 16
    -valueToPlaceholder Map
    -placeholderToValue Map
    -counters Map
    +redact(text) String
    +restore(text) String
    +counts() Map
    +totalCount() int
    +streamingRestorer() StreamingRestorer
    ~neutralizePlaceholders(text)$ String
  }
  class StreamingRestorer {
    -pending StringBuilder
    +push(chunk) String
    +flush() String
  }
  RedactionSession ..> PiiDetector
  PiiDetector ..> Checksums
  PiiDetector ..> Match
  Match --> PiiType
  StreamingRestorer --> RedactionSession
```

### 3.4 Routing and providers

```mermaid
classDiagram
  class LlmProvider {
    <<interface>>
    +name() String
    +chat(body, options) ProviderResponse
    +stream(body, options) ProviderStream
  }
  class OpenAiCompatibleProvider {
    -chatUri URI
    -apiKey String
    -http HttpClient
  }
  class SimulatedProvider {
    -baseLatency Duration
    -perTokenDelay Duration
    ~answerFor(prompt)$ String
  }
  class ProviderStream {
    <<interface>>
    +next() ObjectNode
    +usage() Usage
    +close()
  }
  class ProviderRegistry {
    +SIMULATED_PRIMARY String
    +SIMULATED_FALLBACK String
    +provider(name) Optional
    +route(alias) Optional
    +aliases() List
  }
  class RoutingService {
    +newBreakerRegistry()$ CircuitBreakerRegistry
    +chat(alias, body, options, breakers, attempts) ChatResult
    +stream(alias, body, options, breakers, attempts) StreamResult
    +primaryTarget(alias) Optional
    -execute(...) Outcome
  }
  class StreamOutcome {
    +succeeded()
    +failed(e)
  }
  class ProviderException {
    +status int
    +retryable boolean
    +reason String
    +retryAfter Duration
    +fromStatus(provider, status, message, retryAfter)$ ProviderException
    +isProviderConfigFault(status)$ boolean
    +asRetryable() ProviderException
  }
  class Attempt {
    <<record>>
    provider String
    model String
    outcome String
    status int
    reason String
    latencyMs long
  }
  OpenAiCompatibleProvider ..|> LlmProvider
  SimulatedProvider ..|> LlmProvider
  RoutingService --> ProviderRegistry
  ProviderRegistry o-- LlmProvider
  RoutingService ..> ProviderException
  RoutingService ..> Attempt
  RoutingService ..> StreamOutcome
  LlmProvider ..> ProviderStream
```

### 3.5 Budgets and rate limits

```mermaid
classDiagram
  class BudgetService {
    ~STALE_AFTER Duration = 15 min
    +reserve(tenantId, keyId, amount) Reservation
    +settle(reservation, actual)
    +release(reservation)
    +setLimits(tenantId, keyId, daily, monthly)
    +carryOverUsage(tenantId, fromKey, toKey)
    +usage(tenantId, keyId) List~PeriodUsage~
    +releaseStaleReservations()
    -holdOn(...) UUID
  }
  class Reservation {
    <<record>>
    id UUID
    periodIds List
    amount BigDecimal
    +isNone() boolean
  }
  class Limits {
    <<record>>
    dailyInr BigDecimal
    monthlyInr BigDecimal
  }
  class PricingService {
    +costInr(provider, model, usage) BigDecimal
    +priceOf(provider, model) Price
  }
  class RateLimiter {
    +tryAcquire(key, perMinute, cost) Optional~Duration~
    +tryAcquire(key, capacity, ratePerSecond, cost) Optional~Duration~
    +peek(key, perMinute) Optional~Duration~
  }
  BudgetService ..> Reservation
  BudgetService ..> Limits
  GatewayService --> BudgetService
  GatewayService --> PricingService
  GatewayService --> RateLimiter
  AuthController --> RateLimiter
  DemoController --> RateLimiter
```

### 3.6 Authentication

```mermaid
classDiagram
  class ApiKeyService {
    +KEY_PREFIX String = pk_live_
    ~CACHE_TTL Duration = 15 s
    +issue(tenantId, policyId, name) IssuedKey
    +authenticate(presentedKey) ApiKeyPrincipal
    +principalFor(tenantId, keyId) Optional
    +revoke(tenantId, keyId) boolean
    +invalidateAll()
    ~hash(plaintext) String
  }
  class ApiKeyPrincipal {
    <<record>>
    keyId UUID
    tenantId UUID
    keyPrefix String
    keyName String
    policy Policy
  }
  class SecurityConfig {
    +securityFilterChain(http, jwt, sessions, props)
    +passwordEncoder() PasswordEncoder
  }
  class SessionCookieFilter {
    +COOKIE String = prahari_session
    #doFilterInternal(request, response, chain)
  }
  class JwtService {
    +issue(principal, tokenVersion) String
    +verify(token) Optional~Session~
  }
  class UserSessions {
    ~CACHE_TTL Duration = 10 s
    +current(userId) Optional~UserState~
    +revokeAll(userId)
  }
  class AuthController {
    +login(body, request)
    +demo()
    +logout(principal)
    +me(principal) Me
    +csrf(token) Map
    +options() Options
  }
  class AdminPrincipal {
    <<record>>
    userId UUID
    tenantId UUID
    email String
    role Role
    +canWrite() boolean
  }
  ApiKeyService --> ApiKeyRepository
  ApiKeyService --> PolicyRepository
  ApiKeyService ..> ApiKeyPrincipal
  SecurityConfig ..> SessionCookieFilter
  SessionCookieFilter --> JwtService
  SessionCookieFilter --> UserSessions
  AuthController --> JwtService
  AuthController --> UserSessions
  AuthController --> RateLimiter
  SessionCookieFilter ..> AdminPrincipal
```

### Key takeaways

- `GatewayService` depends on every core service; nothing in the core depends back on it.
- Pure-function classes (`EntityFingerprint`, `ContentGuard`, `CacheKeys`, `PiiDetector`, `Checksums`) are static and stateless.

---

## 4. Algorithms

### 4.1 PII: detect, resolve overlaps, number placeholders, neutralize spoofing, restore streams

#### Detection rules (`PiiDetector.BUILT_IN`)

| Type | Pattern (simplified) | Validator |
|---|---|---|
| EMAIL | `local@domain.tld`, not preceded by `[\w.+-]` | none |
| AADHAAR | `[2-9]\d{3}[ -]?\d{4}[ -]?\d{4}`, no digit touching it and no 4-digit group next to it, unless that belongs to a date or to a second ID (three or more groups) | Verhoeff on the 12 digits |
| AADHAAR (labelled) | the word `Aadhaar` or `UIDAI`, then within 25 characters 12 or 16 digits with optional separators, no group of 1–4 digits after them unless it starts a date | none: the label is enough |
| PAN (GSTIN form) | `\d{2}` + 5 letters + 4 digits + letter + `[1-9A-Z]` + `Z` + check char, 15 total | PAN holder type at position 6 **and** GSTIN mod-36 check |
| PAN | 5 letters + 4 digits + 1 letter, no letters touching | 4th letter ∈ {A, B, C, F, G, H, L, J, P, T} |
| CARD | 13–19 digits with optional space/hyphen separators | Luhn, and not one repeated digit |
| CARD (next to another number) | `CardDetector`: 4-4-4-4, 4-6-5, 4-6-4 or 13–19 digits together; after a failed check the search continues inside the rejected text | same |
| UPI | `handle@psp` where psp is letters only and not followed by `.letters` (that would be an email) | none |
| IFSC | `\b[A-Z]{4}0[A-Z0-9]{6}\b` | none |
| PHONE | optional `+91`/`91`/`0`, then `[6-9]\d{4}[ -]?\d{5}`, no digit or `+` before, no digit after | none |
| ACCOUNT | label (`a/c`, `acct`, `acc`, `account`, `khata`) + optional dot + optional `no`/`number`/`#` (also `account_number`, `accountNumber`) + optional quote + optional `is`/`:`/`-`, then group 1: 9–18 digits with optional separators. Before a date or mobile number, group 1 stops there | not one repeated digit |
| ADDRESS | `AddressDetector`, see below | — |
| CUSTOM | `CustomTermsDetector`: `(?<![\p{L}\p{N}])(?:term1|term2|...)(?![\p{L}\p{N}])`, terms quoted, longest first, case-insensitive | — |
| SECRET | `SecretDetector`: a credential's own shape, or label + separator + value; only when the policy includes `SECRET` | stricter for weaker separators; references and masks rejected |
| PERSON | Not a rule: `NameDetector` asks the opt-in NER model (`OnnxNameModel`, ADR-0015); only when the policy includes `PERSON` | clean-up in `NameSpans` |

A GSTIN is masked whole as `PAN`, because it embeds the holder's PAN. If the GSTIN's check
character is wrong, the second PAN rule still finds the PAN inside it (digits may touch a PAN,
letters may not).

#### Addresses (`AddressDetector`)

```text
for each PIN code (6 digits, first 1-9, optional space after 3, not part of a longer number; a date or phone may follow):
    floor = nearest clause boundary before it, at most 200 chars back
            (':' ';' '?' '!' a blank line, or '. ' unless the word before is 1-3 letters: "No.", "Rd.")
    segments = text between floor and the PIN code, split on ',' and '\n', walked right to left;
               stop at a segment longer than 60 chars
    cue segment = the leftmost segment with an address word (road, nagar, sector, colony, floor, near, ...)
                  or a numbered unit (flat|house|h.no|plot|door|d.no|room|shop followed by a digit)
    if none: no address
    start = the first cue in that segment, moved back over capitalised words and words with digits
            ("Sai Residency", "3rd Floor"); stop at lower-case prose ("deliver to")
    if start is the segment's first word: also take a short house number (<= 12 chars, has a digit, not 5+ bare digits)
            that ends the segment before ("14, 2nd Cross", "B-404, Green Park Apartments")
    if any function word (to, the, grew, code, order, ...) lies between start (or the PIN segment)
            and the PIN code: no address
    match = [start, end of PIN code)
    if no address and a label precedes the PIN code ("PIN:", "Pin code"): try again from the label.
            After a bare "PIN", the text back to the last comma must be empty or start with a capital
```

Every PIN code walks back at most 200 characters, so the detector is linear in the text
length (`PiiCoverageTest.manyPinCodesStayFast`).

#### Folding

Matching runs on `fold(text)`, a copy of **the same length** where Unicode decimal digits
(Devanagari `२३४५`, fullwidth `２３`) become ASCII digits, non-breaking and other fixed-width
spaces become `' '`, Unicode dashes become `'-'`, and fullwidth ASCII letters and symbols
become ASCII. Because every character maps to exactly one character, match positions in the
folded copy are valid in the original, and the **original** text is reported as the value.

#### Overlap resolution (`detect`)

```text
candidates = all (rule matches whose validator passes), minus Aadhaar/card/phone matches inside a UUID
sort candidates by: length descending, then PiiType order (EMAIL < ACCOUNT < AADHAAR < ... < ADDRESS < CUSTOM < SECRET), then start
accepted = TreeMap<start, match>            // non-overlapping by construction
for c in candidates except CUSTOM and SECRET:
    before = accepted.floorEntry(c.start)   // nearest accepted starting at or before c
    if before exists and before.end > c.start: skip c
    after = accepted.higherEntry(c.start)   // nearest accepted starting after c
    if after exists and after.start < c.end: skip c
    accepted.put(c.start, c)
for c in CUSTOM candidates, then SECRET:     // never cut
    skip c if it is inside an accepted match; else merge c with every match it overlaps
if PERSON is enabled: add the model's names, keeping only the parts outside every accepted match
return accepted.values()                     // ordered by position
```

Longest wins, so an email `ravi.kumar@okaxis.com` is never also reported as a UPI ID. Only the
two neighbours in the tree can overlap, so this is O(n log n) and dense adversarial input cannot
make it quadratic (`PiiDetectorTest.denseInputStaysFast`).

#### Redaction and placeholder numbering (`RedactionSession.redact`)

```text
redact(text):
    if no enabled types: return text
    safe = neutralizePlaceholders(text)
    matches = PiiDetector.detect(safe, enabled, customTerms, names)
    output = safe with each match replaced by placeholderFor(type, value)

placeholderFor(type, value):
    key = type + NUL + normalize(type, value)
    if key seen: return its placeholder           // same value → same placeholder
    n = counters[type] + 1                        // numbered per type, in order of appearance
    if n > 999_999: error
    placeholder = "[" + TYPE + "_" + n + "]"      // e.g. [AADHAAR_1]
    remember both directions; return placeholder

normalize:
    AADHAAR, CARD → digits only
    PHONE        → last 10 digits ("+91 98765 43210" == "09876543210" == "9876543210")
    EMAIL, UPI, PAN, IFSC, CUSTOM → folded, lowercase
    SECRET       → unchanged (case matters)
    ACCOUNT      → digits only
    ADDRESS, PERSON → folded, lowercase, runs of whitespace collapsed
```

One session is used for the whole request: every message's `content` (string or text parts)
and every `tool_calls[].function.arguments` / `function_call.arguments`. So the same value in
the system prompt and in the last user message gets the same placeholder. Counts per type are
kept; values are never exposed outside the session.

#### Spoofing neutralization

Problem: a caller types `[PHONE_1]` in one message, and a real phone number elsewhere is masked
as `[PHONE_1]`. If the model repeats the caller's typed text, restore would print the real
number. Fix, before detection:

```text
neutralizePlaceholders(text):
    for every match of \[(<every PiiType name>)_(\d{1,6})] in text:
        insert a zero-width space (U+200B) right after "["
```

`[​PHONE_1]` no longer matches the placeholder pattern, so it can never be restored.

#### Restore

`restore(text)` replaces each match of the placeholder pattern with its value from this
session's map; unknown placeholders are left as they are (`Matcher.quoteReplacement` keeps `$`
and `\` in values literal).

#### Streaming restore across chunk boundaries (`StreamingRestorer`)

```text
PARTIAL = \[[A-Z]{0,7}(?:_\d{0,6})?$      // something that could still grow into a placeholder

push(chunk):
    pending += chunk
    i = last index of "[" in pending
    if i exists and (pending.length - i) < 16 and pending[i..] matches PARTIAL:
        ready = pending[0..i]; pending = pending[i..]     // hold the possible placeholder
    else:
        ready = pending; pending = ""
    return session.restore(ready)

flush():
    return session.restore(pending); pending = ""
```

Example: chunks `"call [PHO"`, `"NE_1] now"`. The first push emits `"call "` and holds
`"[PHO"`. The second push makes `"[PHONE_1] now"`; there is no `[` that could still be
partial, so all of it is emitted, restored. The hold-back is at most 15 characters, so streaming
latency barely changes. `StreamingRestorerPropertiesTest` (jqwik) checks that *any* way of
splitting the text into chunks gives exactly the same output as restoring it whole.

In `GatewayService.callStreaming` there is one restorer per choice for `delta.content`, and one
per (choice, tool-call index) for streamed tool arguments. On a chunk with `finish_reason`,
held-back text is flushed into that chunk's delta (a delta is added if the chunk had none), and
held-back tool arguments are emitted as extra `tool_calls` deltas with the same `index`. If the
stream ends without a finish reason, a final tail chunk carries any remainder.

### 4.2 Exact cache key derivation (`CacheKeys.of`)

Input is the **redacted** request.

```text
last = messages[-1]
finalUser = normalize(text of last)

scope = JSON {
  "model":   alias,
  "history": [ for each message except the last:
                 { role, content: normalize(text), name?, tool_calls?, tool_call_id?, function_call? } ],
  "name":    last.name (if present),
  "params":  { every top-level key not in NEUTRAL_PARAMS, sorted }
}
NEUTRAL_PARAMS = messages, model, stream, stream_options, user, metadata, store, n, service_tier,
                 safety_identifier, prompt_cache_key

scopeHash = sha256(serialize(scope))
exactHash = sha256(scopeHash + "\n" + finalUser)

normalize(s): strip ends, convert CRLF/CR to LF, strip trailing spaces per line,
              keep leading indentation and line breaks, collapse runs of spaces/tabs/NBSP inside a line
```

Why each part:

| Part | Reason |
|---|---|
| Model alias | Different aliases route to different models |
| History, roles, names, tool calls | The same question in a different conversation can need a different answer |
| System prompt (in history) | Different instructions, different answers; PaySetu's prompt scopes its entries |
| Every other parameter | `temperature`, `max_tokens`, `seed` and provider-specific parameters can change the output |
| Normalised whitespace | `"reset  password"` and `"reset password"` hit the same entry |
| Kept indentation and line breaks | They carry meaning in code and YAML |
| Final message separate from scope | Semantic lookups search only within one scope; the final message is what gets embedded |
| Tenant | Not in the hash, but every query filters by `tenant_id`; the unique index is `(tenant_id, exact_hash)` |

Note that the API key is **not** in the key: keys of the same tenant share cache entries (the
`api_key_id` column records who stored it, for purging by key).

**Eligibility** (`CacheKeys.ineligibilityReason` and `GatewayService.lookupCache`). The cache is
bypassed, with an internal reason on `GatewayContext.cacheBypassReason`, when:

| Reason | Condition |
|---|---|
| `disabled_by_policy` | `cache_enabled = false` |
| `no_store_header` | `x-prahari-cache-control` contains `no-store` |
| `temperature_above_0.3` | explicit `temperature` > `prahari.cache.eligible-max-temperature` (0.3); absent temperature is cacheable |
| `tools_present` | `tools`, `functions` or `tool_choice` present |
| `multiple_choices` | `n` ≠ 1 (validation already rejects this) |
| `logprobs_requested` | `logprobs: true` |
| `last_message_not_user` | last role is not `user` |
| `non_text_content` | any content part that is not `type: text`, in any message |
| `unredacted_pii` | PII mode is `ALLOW`, or the policy masks only some types, **and** a probe with all standard types, plus `SECRET` when the policy lists it, finds PII: caching would store raw PII |
| `cache_error` | lookup threw (database or embedder failure); the request continues upstream |

The bypass reason is not written to the request log or headers today; the log only records
the outcome `bypass`.

### 4.3 Semantic lookup, entity fingerprint and content guard

#### Lookup (`ResponseCache.lookup`)

```text
fingerprint = EntityFingerprint.of(finalUser)
exact = findExact(tenant, exactHash, now)
if exact: recordHit; return EXACT (similarity 1.0)
if not policy.semanticCacheEnabled: return MISS
if embedder.truncates(finalUser): return MISS          // >128 tokens: tails would be ignored
v = embedder.embed(finalUser)
if not usable(v): return MISS                          // zero, NaN or infinite vector
candidates = findNearest(tenant, scopeHash, embedder.name(), v, now, 5)   // best first
blocked = null
for c in candidates:
    if not (c.similarity >= policy.similarityThreshold): break   // also stops on NaN
    if c.fingerprint == fingerprint and not ContentGuard.conflicts(finalUser, c.prompt, c.answer):
        recordHit(c); return SEMANTIC(c, similarity)
    blocked = blocked or c
if blocked: return GUARD_BLOCKED(similarity of blocked)
return MISS(best similarity or null)
```

#### Nearest-neighbour SQL (`CacheRepository.findNearest`)

Runs in a read-only transaction. If pgvector is 0.8 or newer (checked once from
`pg_extension`), it first runs `SELECT set_config('hnsw.iterative_scan', 'relaxed_order', true)`
so the HNSW scan keeps going until enough rows pass the filters:

```sql
WITH nearest AS MATERIALIZED (
    SELECT id, entity_fingerprint, prompt_redacted, response_redacted::text AS response,
           embedding <=> ?::vector AS distance
    FROM cache_entries
    WHERE tenant_id = ? AND scope_hash = ? AND embedding_model = ? AND expires_at > ?
      AND embedding IS NOT NULL
    ORDER BY distance
    LIMIT ?)
SELECT id, entity_fingerprint, prompt_redacted, response, 1 - distance AS similarity
FROM nearest
ORDER BY distance
```

`<=>` is cosine distance, so `1 - distance` is cosine similarity. The `embedding_model`
filter means MiniLM vectors are never compared with hashing vectors. The materialised CTE
restores exact distance order after the relaxed scan.

#### Entity fingerprint (`EntityFingerprint.of`)

```text
parts = []
fold digits of other scripts to ASCII; "a.m." → "am", "p.m." → "pm"
extract and blank out (same length) in order:
    PII placeholders  [A-Z]+_\d+   → "ph:[AADHAAR_1]"
    URLs              https?://…   → "url:<lowercased>"
    emails                          → "email:<lowercased>"
scan the rest token by token (words, numbers, currency symbols, % and sentence ends):
    sentence end (. ! ? newline)          → mark sentence start
    number like 5,000 or 3.5              → "num:<normalised>"   ("5,000" == "5000", "5.0" ≠ "5")
    currency (₹, rs, inr, rupee(s), $, usd, dollar(s), €, eur, euro(s), £, gbp) → "cur:<code>"
    scale (hundred, thousand, lakh/lac, crore/cr, million/mn, billion/bn, percent, %) → "unit:<scale>"
    unit right after a number (days, hours, kg, km, gb, am, pm, …)  → "unit:<unit>"   ("how many days" alone is neutral)
    < > <= >= = != + - * / right before a number → "op:<sign>"   (- and / only with spaces around them)
    first content word within 3 words after "from" → "from:<stem>"
    word containing a digit (ORD-123, v2, 5k) → "id:<lowercased>"
    negation (not, no, never, none, nothing, without, cannot, neither, nor, any *n't) → "neg"
    polar word (enable/disable, credit/debit, buy/sell, above/below, … and their inflections) → "pol:<base>"
    month, weekday, today/tomorrow/yesterday, daily/weekly/… → "time:<word>"
    ALL-CAPS word of 2+ letters (UPI, KYC, SBI), not a common word → "acr:<word>"
    Capitalised word not at a sentence start, not a common word → "name:<word>"
sort parts by position
bind currencies: "cur:inr, num:500" → "num:500, cur:inr"            (₹500 == 500 rupees)
bind qualifiers to the preceding number: num:5, unit:lakh, cur:inr → "num:5:lakh:inr"
stable-sort alphabetically by kind (acr, cur, email, from, id, name, neg, num, op, ph, pol, time, unit, url), keeping order within a kind
join with "|"
```

Order inside a kind matters ("from Ravi to Amit" ≠ "from Amit to Ravi"; 03/04 ≠ 04/03); order
across kinds does not ("pay Meera on Saturday" == "on Saturday pay Meera").

#### Content guard (`ContentGuard.conflicts`)

Runs only when fingerprints are equal, to catch meaning carried by ordinary lowercase words.

```text
words(t) = letters-only tokens, lowercased, possessive "'s" and plural "s"/"ies" stripped
content word = length ≥ 3 and not in a STOP list (function words and generic verbs like "help", "explain", "steps")

swappedModifier(a, b):
    for each word w at position i in a that is a content word in both a and b:
        j = first position of w in b
        for the left neighbour and the right neighbour:
            x = a[i±1], y = b[j±1]
            if x and y are both content words, x ≠ y, x not in b, y not in a: CONFLICT
        // "shipping policy" vs "return policy"; "landlord ravi" vs "landlord amit"

echoesMissingName(newPrompt, cachedPrompt, cachedResponse):
    for each capitalised content word in the cached answer that is not at a sentence start:
        if it appears in the cached prompt but not in the new prompt: CONFLICT
        // cached "Dear Ravi Kumar, ..." must not be served to a request for someone else
```

Added words ("the steps to reset") and reordering ("UPI PIN reset" vs "reset UPI PIN") pass.

#### Store (`ResponseCache.store` and `CacheRepository.insert`)

The vector from the lookup is reused (no second embedding). It is dropped (exact-only entry)
when semantic caching is off, the prompt is too long, or the vector is unusable. The row expires
after the policy TTL.

```sql
INSERT INTO cache_entries (... columns ...) VALUES (..., ?::vector, ..., ?::jsonb, ...)
ON CONFLICT (tenant_id, exact_hash) DO UPDATE SET ... , hit_count = 0, created_at = now()
WHERE cache_entries.expires_at <= now()
```

Two identical misses at the same time both try to store; the first wins and the second does
nothing, unless the existing row has expired, in which case it is replaced.

`GatewayService.maybeStore` stores only when the lookup ran, the answer has text, there are no
tool calls, there is exactly one choice, `finish_reason` is `stop`, and (for streams) the stream
ended without error. A store failure is logged and ignored.

### 4.4 Budgets: reserve, settle, release, sweep, carry over

#### Reserve (`BudgetService.reserve`, `@Transactional`)

```text
// The caller (GatewayService.reserveBudget) computes the amount first:
//   amount = PricingService.costInr(primary provider of alias, Usage(estimated prompt, estimated completion))
//   prompt ≈ Σ(4 + chars/4) per message; completion = max_completion_tokens or max_tokens or 512
limits = cached limits for key (30 s)
if no daily and no monthly limit: return Reservation.NONE
estimate = amount
for each configured period (DAY = today in IST, MONTH = first of this month in IST):
    INSERT INTO budget_periods (...) VALUES (...) ON CONFLICT (api_key_id, period_type, period_start) DO NOTHING
    UPDATE budget_periods SET reserved_inr = reserved_inr + :amount, updated_at = now()
     WHERE api_key_id = :key AND period_type = :type AND period_start = :start
       AND spent_inr + reserved_inr + :amount <= limit_inr
     RETURNING id
    if no row: throw 429 insufficient_quota   // rolls back the other period's hold too
INSERT INTO budget_reservations (id, tenant_id, api_key_id, period_ids, amount_inr)
return Reservation(id, periodIds, amount)
```

The conditional `UPDATE` takes the row lock, so concurrent reservations run one after another
and can never all pass the check (`ConcurrencyIntegrationTest.parallelReservationsNeverOverspend`).

#### Settle and release

```text
settle(reservation, actual):            // @Transactional; call at most once with a non-zero cost
    if NONE: return
    deleted = DELETE FROM budget_reservations WHERE id = :id
    held = deleted == 1 ? reservation.amount : 0      // the sweeper may already have released it
    UPDATE budget_periods
       SET reserved_inr = GREATEST(reserved_inr - :held, 0), spent_inr = spent_inr + :actual
     WHERE id = ANY(:periodIds)

release(reservation) = settle(reservation, 0)     // safe to repeat
```

Deleting the reservation row first makes settle and the sweeper mutually exclusive for the
hold, while the actual cost is always recorded, even for a very slow request
(`BudgetHardeningIntegrationTest.settleAfterTheSweeperReleasedTheHoldStillRecordsSpend`).
`GatewayService.settle` catches failures: the answer still goes out and the hold is left for the
sweeper. On any error path `safeRelease` releases the hold.

#### Sweeper

```text
@Scheduled(every 5 min, first after 1 min)
releaseStaleReservations():
    stale = DELETE FROM budget_reservations WHERE created_at < now - 15 min RETURNING id, period_ids, amount_inr
    for each: UPDATE budget_periods SET reserved_inr = GREATEST(reserved_inr - amount, 0) WHERE id = ANY(period_ids)
```

15 minutes is well above the longest request (streams are cut at 5 minutes), so a live
request's hold is never released early.

#### Limits and rotation

`setLimits` upserts `budget_limits` and updates the current day's and month's `limit_inr`.
Removing a limit keeps the period row and its spend, so removing and re-adding a limit cannot
hand out a fresh budget. `carryOverUsage(from, to)` copies today's and this month's
`spent_inr` to the new key on rotation.

### 4.5 Token bucket SQL (`RateLimiter.tryAcquire`)

```sql
INSERT INTO rate_limit_buckets AS b (bucket_key, tokens, updated_at)
VALUES (:key, :capacity - :cost, clock_timestamp())
ON CONFLICT (bucket_key) DO UPDATE
SET tokens = LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM (clock_timestamp() - b.updated_at)) * :rate) - :cost,
    updated_at = clock_timestamp()
WHERE LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM (clock_timestamp() - b.updated_at)) * :rate) >= :cost
RETURNING tokens
```

- First request for a key: the `INSERT` creates a full bucket minus the cost.
- Later requests: refill by elapsed seconds × rate, capped at capacity; take the cost only if
  enough is available (the `WHERE` on the `DO UPDATE`).
- A row returned = allowed. No row = rejected. Then a `SELECT` computes the currently available
  tokens and `wait = ceil(max(1, (cost − available) / rate))` seconds, used for `Retry-After`.
- If `cost > capacity`, the request is rejected at once with a 60 s wait. The gateway avoids
  this for tpm by charging `min(estimate, tpmLimit)`.
- `clock_timestamp()` is the real time at each statement, not the transaction start.
- A request that passes rpm but fails tpm has still used one rpm token (ADR-0006).

### 4.6 Circuit breakers and fallback classification

Breaker settings (`RoutingService.newBreakerRegistry`, Resilience4j):

| Setting | Value |
|---|---|
| Sliding window | count-based, last 20 calls |
| Minimum calls before judging | 5 |
| Failure-rate threshold | 50% |
| Slow call | > 20 s; slow-call-rate threshold 80% |
| Open duration | 15 s |
| Trial calls when half-open | 2 |

Real traffic shares one registry (`sharedBreakers`), exposed as `prahari_circuit_state`
(0 closed, 1 half-open, 2 open). The demo outage scenario uses its own.

The routing loop (`RoutingService.execute`):

```text
for target in chain(alias):
    breaker = breakers.circuitBreaker(provider.name)
    if not breaker.tryAcquirePermission():
        attempts += skipped(503, circuit_open); last = circuitOpen; continue
    payload = deep copy of body with model = target.model
    try:
        value = call(provider, payload)                 // for streams: open + pull first chunk
        attempts += success
        streaming ? return with StreamOutcome (breaker told when the stream ends)
                  : breaker.onSuccess; return
    catch ProviderException e:
        if not e.retryable:
            breaker.onSuccess                            // provider healthy, request wrong
            attempts += rejected
            throw GatewayException(status = e.status if 4xx else 502, type "upstream_error", code = e.reason)
        breaker.onError; attempts += failed; last = e
    catch RuntimeException e:                            // adapter bug
        breaker.onError (releases a half-open permit); attempts += failed(500); rethrow
misconfigured = last.status in {401, 402, 403, 404}
throw GatewayException(misconfigured ? 502 : 503, "upstream_error", "all_providers_failed",
                       Retry-After = last.retryAfter unless misconfigured)
```

Error classification (`ProviderException`):

| Upstream result | Retryable? | `reason` | Why |
|---|---|---|---|
| Connection refused / reset / DNS | yes | `connection_failed` | Provider-side |
| Timeout (call, stream idle) | yes | `timeout` | Provider-side |
| Stream longer than the maximum | yes | `stream_too_long` | Provider-side |
| 408 | yes | `timeout` | |
| 429 | yes | `rate_limited` | Provider quota; another provider may serve |
| 5xx | yes | `upstream_error` | |
| 401, 402, 403 | yes | `upstream_auth_failed` | Prahari's provider key or billing is wrong, not the caller's request |
| 404 | yes | `upstream_not_found` | Prahari's model name is wrong |
| Invalid JSON body | yes | `bad_response` | |
| Invalid stream chunk | yes | `bad_stream` | |
| Stream interrupted | yes | `stream_interrupted` | |
| In-band `{"error":...}` in a 200 stream | by its `code`/`status` if 400–599, else yes (`stream_error`) | | Gemini sends `{"error":{"code":503}}` when overloaded |
| Any failure before the first stream chunk | forced retryable (`asRetryable`) | | Nothing reached the caller yet |
| 400, 413, 422, other 4xx | **no** | `rejected` | The request itself is invalid or refused |
| Circuit open | (skipped) | `circuit_open` | No network call |

Messages returned to callers are generic ("The model provider rejected this request (HTTP
400)..."); upstream text and provider names stay in logs and attempts
(`RoutingServiceTest.errorsReturnedToCallersDoNotLeakProviderDetails`).

### 4.7 SSE streaming flow and committed-response error handling

```text
callStreaming(ctx, sink):
    result = routing.stream(...)            // provider opened AND first chunk pulled
    try (stream = result.stream):
        sink.begin(headers)                 // 200 + text/event-stream + x-prahari headers, flushed
        ctx.committed = true
        chunk = result.firstChunk
        while chunk != null:
            for each choice c in chunk.choices:
                text = guards[c.index].push(c.delta.content)         // output guard; skipped when the policy has no phrases
                restore text through restorers[c.index]              (record the provider's redacted text for usage and cache)
                if the guard tripped (REPLACE): append the safe answer, finish_reason = "content_filter", send this chunk, stop reading
                restore c.delta.tool_calls[].function.arguments through toolRestorers[c.index][tool.index]
                if c.finish_reason: flush the guard, then the restorers, into this delta
            if chunk has choices, or the caller asked for include_usage: sink.chunk(chunk)
            chunk = stream.next()
        emit tail chunks for anything still held
        sink.done()                         // data: [DONE]
        outcome.succeeded()
        usage = stream.usage() or estimate from the redacted text
    catch ProviderException e:              // failed after the commit
        outcome.failed(e)                   // breaker + attempt marked failed
        status 502; sink.error("upstream_error", e.reason, generic message); sink.done()
        usage = estimate
    catch ClientDisconnectedException:      // caller left; try-with-resources closes upstream
        status 499; usage = estimate
    finally:
        outcome.succeeded()                 // no-op if already reported
    cost = price(usage); settle; store in cache if no error; finish
```

Rules worth remembering:

- **Before commit**, any error becomes a normal JSON error (`GatewayException`) and fallback is
  still possible.
- **After commit** (`ctx.committed`), errors are written in-band by `handle`'s `reportInBand`:
  `data: {"error":{...}}` then `data: [DONE]`.
- Gateway always asks upstream for usage, but forwards a usage-only chunk only if the caller set
  `stream_options.include_usage`.
- A cached answer is replayed as a stream of two chunks (all content with `role`, then an empty
  delta with the cached `finish_reason`), plus a usage chunk if requested. When the
  output guard replaced the answer, the `finish_reason` is `content_filter`.
- `stream-max` (5 min) is kept below the 15-minute budget sweeper, so a stream always settles
  before its hold could be swept.

### 4.8 Request log writer (`RequestLogWriter`)

```text
queue = ArrayBlockingQueue(10_000); unwritten = AtomicInteger
submit(entry):                         // called by GatewayService.finish, never blocks
    unwritten++
    if not queue.offer(entry): unwritten--; prahari_request_logs_dropped_total++

worker (virtual thread "request-log-writer"):
    while running:
        first = queue.poll(500 ms); if none: continue
        batch = [first] + drainTo(up to 199 more)
        writeSafely(batch); unwritten -= batch.size

writeSafely(batch):
    try JDBC batch INSERT; return
    catch: log class name and SQLState only (never row values)
    retry each row alone; count failures in prahari_request_logs_failed_total

stop():                                 // SmartLifecycle
    running = false
    worker.join(up to 10.5 s)           // no interrupt: that would close the JDBC socket mid-insert
    drainAll()                          // write what is queued; wait ≤ 5 s for the in-flight batch
```

Details:

- `clean()` strips NUL characters from text, and a regex removes the `\u0000` JSON escape
  (only where the backslash starts an escape), because PostgreSQL rejects NUL in `TEXT` and
  `JSONB`, and any client can send one inside valid JSON.
- **Shutdown ordering:** phase `DEFAULT_PHASE - 4096`. Spring stops higher phases first; the
  web server's graceful shutdown is at `DEFAULT_PHASE - 1024` and the server itself at
  `DEFAULT_PHASE - 2048`. So the writer stops *after* the server has finished in-flight
  requests, and their logs are still written. `spring.lifecycle.timeout-per-shutdown-phase` is
  15 s, because Render kills the process 30 s after `SIGTERM`.
- Prompt and response text are written only when the policy's `store_content` is true, and
  they are the redacted versions.

### 4.9 Live events fan-out (`LiveEvents`)

```text
subscribers: Map<tenantId, Set<Subscriber>>
subscribe(tenant):
    synchronized(set): if set.size >= 20: throw TooManySubscribersException (429)
    sub = Subscriber(SseEmitter(timeout 10 min), queue = ArrayBlockingQueue(64))
    send event "ready" {}              // on the request thread: commits the headers
    start virtual thread "live-events-<tenant>"

publish(tenant, entry):               // called from GatewayService.finish; never touches the network
    event = LiveEvent.of(entry)        // no text, no key id or prefix
    for sub in subscribers[tenant]: if not sub.queue.offer(event): prahari_live_events_dropped_total++

subscriber thread:
    loop while open:
        next = queue.poll(25 s)
        none  → send SSE comment "keep-alive"      // detects dead connections
        event → send event "request" <json>
    on IOException/IllegalStateException/interrupt: close (remove from set)

stop():                               // phase DEFAULT_PHASE: stops before the web server's graceful phase
    complete every emitter, clear all
```

A slow or stalled browser only fills its own 64-slot queue and loses its own events; requests
and other dashboards are unaffected (`LiveEventsTest.stalledSubscriberDoesNotBlockPublish`).
Ending the streams first matters because graceful shutdown would otherwise wait for these
long-lived requests. Gauge `prahari_live_subscribers` counts open streams.

`subscribe` sends `ready` itself, before it starts the virtual thread. Spring writes that event on the
request thread, which commits the headers. Without this, the virtual thread could commit them while
Spring Security was still adding its own, and Tomcat's header list is not thread-safe: a stream then
failed now and then with `ArrayIndexOutOfBoundsException`.

### Key takeaways

- Every algorithm that touches money or privacy is either one atomic SQL statement or pure,
  property-tested Java.
- Bounded queues everywhere: provider stream lines (64), live events (64 per subscriber),
  request logs (10,000), embedder work (256).

---

## 5. Database schema, table by table

Migrations: `backend/src/main/resources/db/migration/`. Never edit an applied file; add
`V9__...sql`.

| Migration | What it does |
|---|---|
| `V1__baseline.sql` | `vector` extension; all tables except `rate_limit_buckets`; indexes; seed prices for `sim-primary` (USD 0.30 in / 2.50 out per million) and `sim-fallback` (0.10 / 0.40) |
| `V2__rate_limit_buckets.sql` | `rate_limit_buckets` |
| `V3__budget_precision.sql` | Money columns in budgets widened to `NUMERIC(16,6)` (costs are often below ₹0.01) |
| `V4__security_hardening.sql` | `users.token_version`; non-negative checks on budget limits; prices for `gemini-flash-latest` (0.50 / 3.00) and `openai/gpt-oss-20b` on Groq (0.10 / 0.50); forces `store_content = false` on the demo policy |
| `V5__cache_hardening.sql` | `cache_entries.embedding_model`; nulls zero-norm vectors; deletes duplicate exact keys; replaces `idx_cache_exact` with the **unique** index `uq_cache_exact (tenant_id, exact_hash)` |
| `V6__pii_coverage.sql` | `policies.pii_custom_terms TEXT[]`; adds `ACCOUNT`, `ADDRESS` and `CUSTOM` to policies that masked all seven older types and to the column default; deletes all cache entries |
| `V7__ask_prahari.sql` | `doc_embeddings (model, text_hash, embedding vector(384), created_at)`, primary key `(model, text_hash)` |
| `V8__output_guard.sql` | `policies.output_banned_terms`, `output_action` and `output_replacement`; `request_logs.output_guard_action` and `output_guard_hits` |
| `V9__cache_guard_reset.sql` | Empties `cache_entries`: older fingerprints and keys lack details the guard now compares |

### `tenants`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | UUIDv7 from Java |
| `name` | TEXT | |
| `slug` | TEXT UNIQUE | `demo` for the demo tenant |
| `status` | TEXT | `ACTIVE` or `SUSPENDED` (CHECK); a suspended tenant's keys and users stop working |
| `created_at`, `updated_at` | TIMESTAMPTZ | |

### `users`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `tenant_id` | UUID FK → tenants | index `idx_users_tenant` |
| `email` | TEXT UNIQUE | stored lowercase |
| `password_hash` | TEXT | BCrypt; `!disabled` for the demo viewer |
| `role` | TEXT | `OWNER`, `ADMIN`, `VIEWER` (CHECK) |
| `token_version` | INTEGER, default 0 | V4; bumped to revoke sessions |

### `policies`

| Column | Type | Default | Notes |
|---|---|---|---|
| `id`, `tenant_id` | UUID | | UNIQUE (`tenant_id`, `name`) |
| `pii_mode` | TEXT | `REDACT` | CHECK in (`REDACT`, `BLOCK`, `ALLOW`) |
| `pii_types` | TEXT[] | the 10 standard types | V6; every type except `SECRET` and `PERSON` |
| `cache_enabled`, `semantic_cache_enabled` | BOOLEAN | true, true | |
| `similarity_threshold` | DOUBLE | 0.90 | CHECK 0.5–1.0 |
| `cache_ttl_seconds` | INTEGER | 86400 | CHECK > 0; API allows 60–2,592,000 |
| `allowed_models` | TEXT[] | empty = all | |
| `rpm_limit`, `tpm_limit` | INTEGER | 60, 100000 | CHECK > 0 (bootstrap uses 120 / 200,000) |
| `store_content` | BOOLEAN | false | store redacted text in request logs |
| `pii_custom_terms` | TEXT[] | empty | V6; the deny-list |
| `output_banned_terms` | TEXT[] | empty | V8; phrases the model may not say |
| `output_action` | TEXT | `MASK` | V8; CHECK in (`MASK`, `REPLACE`) |
| `output_replacement` | TEXT | null | V8; the safe answer for `REPLACE`, at most 500 characters |

### `api_keys`

| Column | Type | Notes |
|---|---|---|
| `id`, `tenant_id` (index), `policy_id` FK | UUID | |
| `name` | TEXT | |
| `prefix` | TEXT UNIQUE | first 16 characters (`pk_live_` + 8), used for lookup |
| `key_hash` | TEXT | hex HMAC-SHA-256 |
| `status` | TEXT | `ACTIVE` / `REVOKED` |
| `last_used_at`, `expires_at`, `created_at`, `updated_at` | TIMESTAMPTZ | `expires_at` is checked but not set by the API today |

### `budget_limits`

`api_key_id` PK/FK (ON DELETE CASCADE), `tenant_id`, `daily_limit_inr`, `monthly_limit_inr`
(`NUMERIC(16,6)`, nullable = no limit, non-negative since V4), `updated_at`. No row = unlimited.

### `budget_periods`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `tenant_id`, `api_key_id` | UUID FKs | key FK cascades |
| `period_type` | TEXT | `DAY` or `MONTH` |
| `period_start` | DATE | IST date |
| `limit_inr`, `spent_inr`, `reserved_inr` | NUMERIC(16,6) | each CHECK ≥ 0 |
| | | UNIQUE (`api_key_id`, `period_type`, `period_start`) |

### `budget_reservations`

`id` PK, `tenant_id`, `api_key_id` (cascade), `period_ids UUID[]`, `amount_inr NUMERIC(16,6)`,
`created_at` with index `idx_budget_reservations_created` (for the sweeper).

### `model_pricing`

`model`, `provider`, `input_per_mtok`, `output_per_mtok` (`NUMERIC(12,6)`, USD per million),
`currency` (default USD), `effective_from` DATE. PK (`provider`, `model`, `effective_from`).
To change a price, add a row with a later `effective_from`.

### `cache_entries`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `tenant_id` | UUID FK | |
| `api_key_id` | UUID FK, ON DELETE SET NULL | who stored it; used to purge by key |
| `scope_hash`, `exact_hash` | TEXT | SHA-256 hex |
| `embedding` | `vector(384)` | nullable: exact-only entries |
| `embedding_model` | TEXT | V5; `local-minilm` or `hashing` |
| `entity_fingerprint` | TEXT | |
| `prompt_redacted` | TEXT | final user message, redacted |
| `response_redacted` | JSONB | a `CachedCompletion` |
| `model_alias` | TEXT | |
| `hit_count` | INTEGER | |
| `expires_at`, `created_at` | TIMESTAMPTZ | |

Indexes: `uq_cache_exact` UNIQUE (`tenant_id`, `exact_hash`) (V5), `idx_cache_scope`
(`tenant_id`, `scope_hash`), `idx_cache_expires`, `idx_cache_embedding` HNSW
(`embedding vector_cosine_ops`).

### `request_logs`

| Column | Type | Notes |
|---|---|---|
| `id` | UUID PK | |
| `tenant_id` | UUID FK | |
| `api_key_id` | UUID | not a FK |
| `request_id` | TEXT | `req_...`; index `idx_request_logs_request_id`, used to open a request by its public ID |
| `model_alias`, `provider`, `model` | TEXT | `provider = cache` on hits |
| `status` | TEXT | `success` / `error` |
| `http_status` | INTEGER | includes 499 |
| `error_code` | TEXT | |
| `cache_outcome` | TEXT | `exact`, `semantic`, `miss`, `guard_blocked`, `bypass` |
| `similarity` | DOUBLE | |
| `prompt_tokens`, `completion_tokens` | INTEGER | |
| `cost_inr`, `saved_inr` | NUMERIC(14,6) | |
| `redaction_counts` | JSONB | `{"AADHAAR": 1}` |
| `fallback_chain` | JSONB | list of `Attempt` |
| `stage_timings` | JSONB | `{"auth": 0.02, "provider": 698.8, ...}` |
| `output_guard_action`, `output_guard_hits` | TEXT, INTEGER | V8; `MASK` or `REPLACE` (null when nothing matched), and the number of phrases found |
| `latency_ms` | INTEGER | |
| `streamed` | BOOLEAN | |
| `prompt_redacted`, `response_redacted` | TEXT | only with `store_content`; masked first, then cut to 8,000 characters plus `[truncated]` (`GatewayService.truncateForStorage`) |
| `created_at` | TIMESTAMPTZ | index `idx_request_logs_tenant_created` (`tenant_id`, `created_at DESC`, `id DESC`) for keyset paging |

### `audit_events`

`id`, `tenant_id`, `actor_user_id`, `action` (`key.created`, `key.rotated`, `key.revoked`,
`key.budget_changed`, `key.policy_changed`, `policy.created`, `policy.updated`, `cache.purged`),
`target_type`, `target_id`, `details JSONB`, `created_at`; index (`tenant_id`, `created_at DESC`).

### `rate_limit_buckets`

`bucket_key TEXT PK`, `tokens DOUBLE`, `updated_at TIMESTAMPTZ DEFAULT clock_timestamp()`.

### Key takeaways

- Money is `NUMERIC(16,6)` in budgets and `NUMERIC(14,6)` in logs: exact, never floating point.
- The unique exact-key index (V5) turns a race into a harmless no-op.

---

## 6. API reference and error envelopes

### 6.1 Gateway (`/v1`, API key)

| Method and path | Purpose | Notes |
|---|---|---|
| `POST /v1/chat/completions` | Chat completion, JSON or SSE | Headers in: `Authorization: Bearer pk_live_...`, optional `x-prahari-cache-control`, `x-prahari-pii-mode`, `x-prahari-show-redacted` (echoes the masked last user message in `x-prahari-redacted-prompt`). Body ≤ 1 MiB, ≤ 200 messages, `n` = 1 |
| `GET /v1/models` | Aliases the key may use | `{"object":"list","data":[{"id":"prahari/fast","object":"model","created":0,"owned_by":"prahari"}]}` |

**Error envelope (OpenAI style)**, from `GatewayExceptionHandler`:

```json
{"error": {"message": "...", "type": "...", "param": null, "code": "..."}}
```

| Status | `type` | `code` | When |
|---|---|---|---|
| 400 | `invalid_request_error` | `invalid_request` | empty or non-JSON body, missing `model`/`messages`, message without `role`, too many messages, bad `x-prahari-pii-mode`, `n` ≠ 1 (with `param: "n"`) |
| 401 | `authentication_error` | `invalid_api_key` | missing, malformed, unknown, revoked or expired key; suspended tenant |
| 403 | `permission_error` | `model_not_allowed` | alias not in the policy's allowed models |
| 403 | `permission_error` | `pii_blocked` | `BLOCK` mode found PII |
| 404 | `invalid_request_error` | `model_not_found` | unknown alias |
| 413 | `invalid_request_error` | `request_too_large` | body over `max-request-bytes` |
| 429 | `rate_limit_error` | `rate_limit_exceeded` | rpm/tpm bucket empty; `Retry-After` set |
| 429 | `insufficient_quota` | `insufficient_quota` | daily or monthly budget exhausted |
| 4xx (upstream's) | `upstream_error` | provider reason, e.g. `rejected` | provider rejected the request |
| 502 | `upstream_error` | `all_providers_failed` | every provider failed and the last failure was a provider-config fault |
| 503 | `upstream_error` | `all_providers_failed` | every provider failed or was skipped; `Retry-After` if known |
| 503 | `server_error` | `pii_detector_unavailable` | the policy masks names (`PERSON`) and the name model is off, loading or failing; `Retry-After` set |
| 500 | `server_error` | `internal_error` | unexpected error; message includes the request ID |

In a committed stream, the same envelope is sent as an SSE `data:` line, followed by
`data: [DONE]`. A disconnect is logged as 499 `client_disconnected` and nothing is sent.

### 6.2 Admin and auth (`/api/v1`, session cookie + CSRF on writes)

| Method and path | Role | Purpose |
|---|---|---|
| `GET /api/v1/auth/csrf` | public | Returns `{headerName, token}` and sets `XSRF-TOKEN` |
| `POST /api/v1/auth/login` | public (CSRF required) | `{email, password}` → `Me`; sets `prahari_session` |
| `POST /api/v1/auth/demo` | public (CSRF required) | Demo VIEWER session → `Me`; 404 when `PRAHARI_DEMO_ENABLED=false` |
| `GET /api/v1/auth/options` | public | `{demoEnabled}`, so the sign-in page can hide the demo button |
| `POST /api/v1/auth/logout` | signed in | Revokes all the user's sessions (not the shared demo viewer's); 204 |
| `GET /api/v1/auth/me` | signed in | `{userId, tenantId, email, role, canWrite}` |
| `GET /api/v1/keys` | any role | Keys with limits and current usage |
| `POST /api/v1/keys` | OWNER, ADMIN | `{name, policyId, dailyLimitInr?, monthlyLimitInr?}` → 201 `{key, plaintext}`. 409 for the reserved names `demo-support-bot` and `docs-bot` |
| `POST /api/v1/keys/{id}/rotate` | OWNER, ADMIN | New key with same name, policy, limits and carried-over spend; old revoked → `{key, plaintext}` |
| `POST /api/v1/keys/{id}/revoke` | OWNER, ADMIN | 404 if not active; 409 for the keys Prahari uses itself (`demo-support-bot`, `docs-bot`), which can only be rotated |
| `PUT /api/v1/keys/{id}/budget` | OWNER, ADMIN | `{dailyLimitInr, monthlyLimitInr}` (0 to 1,000,000,000, 6 decimals) |
| `PUT /api/v1/keys/{id}/policy` | OWNER, ADMIN | `{policyId}` |
| `GET /api/v1/policies` | any role | List |
| `POST /api/v1/policies`, `PUT /api/v1/policies/{id}` | OWNER, ADMIN | Validated `PolicyInput` |
| `GET /api/v1/pii/status` | any role | `{names}`: `OFF`, `LOADING`, `READY` or `FAILED`, the state of the name model |
| `DELETE /api/v1/cache[?keyId=]` | OWNER, ADMIN | Purge the tenant's or one key's entries → `{purged}` |
| `GET /api/v1/audit-events` | any role | Latest 100 |
| `GET /api/v1/requests?limit=&cursor=&model=&status=&cache=` | any role | Keyset pagination: `(created_at, id) < cursor`, `limit` 1–200 (default 50), `nextCursor` is base64url of `time|id` |
| `GET /api/v1/requests/{id}` | any role | Detail by row UUID or by the public `req_...` request ID: attempts, stage timings, redacted text if stored |
| `GET /api/v1/metrics/summary?range=1h\|24h\|7d` | any role | Counts, hit rate, cost, savings, p50/p95 latency (SQL `percentile_cont`), redactions, fallbacks |
| `GET /api/v1/metrics/timeseries?range=` | any role | `date_bin` buckets of 2 min / 1 h / 6 h |
| `GET /api/v1/events/stream` | any role | SSE: `ready`, then `request` events; 429 beyond 20 streams per tenant |
| `GET /api/v1/network-check` | OWNER, ADMIN | The caller's own forwarding headers, `remoteAddr`, `trustedProxyHops` and `resolvedClientIp`; used to set `PRAHARI_TRUSTED_PROXY_HOPS` |

**Error envelope (RFC 9457 problem details)**, `application/problem+json`, from
`AdminExceptionHandler`:

```json
{"type": "about:blank", "title": "Validation failed", "status": 400,
 "detail": "name: must not be blank", "instance": "/api/v1/keys"}
```

| Status | Title | When |
|---|---|---|
| 400 | `Invalid request` / `Validation failed` | bad input, malformed parameter, bad cursor |
| 401 | (empty body from the entry point) or `Sign-in failed` | no session; wrong email or password |
| 403 | `Forbidden` | VIEWER tried to write ("This account is read-only."). A missing or wrong CSRF token is also a 403, raised by Spring Security's filter before any controller runs |
| 404 | `Not found` | key, policy or request not in this tenant |
| 409 | `Conflict` | rotating a revoked key; revoking a built-in key; creating a key with a reserved name; policy name already in use |
| 429 | `Too many login attempts` | login limits, with `Retry-After` |

### 6.3 Demo (`/api/v1/demo`, public, CSRF-exempt)

With `PRAHARI_DEMO_ENABLED=false` the scenarios answer 404 `demo_disabled`. `/models` and
`/playground` then need a session, and `/playground` also needs a CSRF token.

| Method and path | Limit per IP | Purpose |
|---|---|---|
| `GET /api/v1/demo/models` | none | `[{id, real}]`. Needs a session when the demo is off |
| `POST /api/v1/demo/scenarios/cache/run` | 6/min | Five-step cache trace |
| `POST /api/v1/demo/scenarios/pii/run` | 6/min | Optional `{message}` (≤ 2,000 chars) |
| `POST /api/v1/demo/scenarios/outage/run` | 6/min | Six requests with the primary failing |
| `POST /api/v1/demo/playground` | 20/min | `{message, model?, bypassCache}`; real models capped per day (`429 demo_quota_exhausted`) |

The scenarios and the playground also share a global 120/min bucket; `/models` is not limited. Errors are `{title, code}`.

### 6.3a Ask Prahari (`/api/v1/ask`, public, CSRF-exempt)

| Method and path | Limit per IP | Purpose |
|---|---|---|
| `GET /api/v1/ask/status` | none | `{chunks, embedded, answers}` |
| `POST /api/v1/ask/search` | 30/min | `{question}` in the body (never in the URL, which proxies log); up to 8 sources, one per section: `{number, path, title, headings, anchor, excerpt}` |
| `POST /api/v1/ask` | 6/min | `{question}` (1–300 characters); returns `answer` with `[n]` citations or a `reason`, always `sources`, and `trace` when the model was called |

A global 300/min bucket covers search and answers, but not `/status`; written answers also use the `ask-answers` daily bucket.

### 6.4 Probes, metrics and docs

| Path | Port | Notes |
|---|---|---|
| `/livez`, `/readyz` | main (8080) | Liveness; readiness includes the database |
| `/actuator/health`, `/actuator/info`, `/actuator/prometheus` | management (9091) | Internal only |
| `/api/v1/openapi`, `/api/v1/docs` | main | springdoc, when `SPRINGDOC_ENABLED` is true (default) |

### Key takeaways

- `/v1` speaks OpenAI errors; `/api/v1` speaks RFC 9457 problem details; the demo has its own small shape.
- Writes need both a role and a CSRF token.

---

## 7. Configuration that matters

Almost all in `backend/src/main/resources/application.yml` (the log-retention default is a `@Value` default in `observability/MaintenanceJobs.java`); environment variables override.

| Property (env var) | Default | Effect |
|---|---|---|
| `spring.threads.virtual.enabled` | `true` | Virtual thread per request |
| `spring.datasource.*` (`SPRING_DATASOURCE_URL/USERNAME/PASSWORD`) | local `prahari` | Postgres with `vector` |
| `spring.datasource.hikari.maximum-pool-size` (`DB_POOL_SIZE`) | 10 | Concurrent DB connections (5 on Render) |
| `hikari.data-source-properties.logServerErrorDetail` | false | Keeps row values (redacted prompts) out of driver error messages |
| `spring.lifecycle.timeout-per-shutdown-phase` | 15 s | Fits Render's 30 s kill window |
| `server.port` (`PORT`) | 8080 | |
| `server.shutdown` | graceful | Drain in-flight requests |
| `server.forward-headers-strategy` | none | See `ClientIpResolver` |
| `management.server.port` (`MANAGEMENT_PORT`) | 9091 | Metrics on an internal port |
| `logging.structured.format.console` (`LOG_FORMAT`) | plain | `ecs` or `logstash` for JSON |
| `prahari.max-request-bytes` | 1,048,576 | Body cap |
| `prahari.max-messages` | 200 | |
| `prahari.timeouts.provider` / `stream-idle` / `stream-max` | 60 s / 30 s / 5 min | Upstream bounds |
| `prahari.inr-per-usd` (`PRAHARI_INR_PER_USD`) | 88.0 | Cost conversion |
| `prahari.security.key-pepper` (`PRAHARI_SECURITY_KEY_PEPPER`) | dev value | HMAC key for API-key hashes; required in production |
| `prahari.security.jwt-secret` (`PRAHARI_SECURITY_JWT_SECRET`) | dev value | JWT signing key; ≥ 32 bytes, different from the pepper |
| `prahari.security.jwt-ttl` | 8 h | Session length |
| `prahari.security.secure-cookies` (`PRAHARI_SECURE_COOKIES`) | false | `Secure` cookies; also turns on strict secrets checking |
| `prahari.network.trusted-proxy-hops` (`PRAHARI_TRUSTED_PROXY_HOPS`) | 1 | X-Forwarded-For entries to trust |
| `prahari.pricing.default-input-per-mtok` / `default-output-per-mtok` | 1.00 / 5.00 | Charge for unpriced real models |
| `prahari.cache.eligible-max-temperature` | 0.3 | Above this, bypass |
| `prahari.embedding.provider` (`PRAHARI_EMBEDDING_PROVIDER`) | `local` | `local` or `hashing` |
| `prahari.embedding.model-dir` (`PRAHARI_EMBEDDING_MODEL_DIR`) | `models/all-MiniLM-L6-v2` | Pre-fetched model files |
| `prahari.pii.names.enabled` / `model-dir` (`PRAHARI_PII_NAMES_ENABLED`, `PRAHARI_PII_NAMES_MODEL_DIR`) | false / `models/distilbert-NER` | Person-name detection (ADR-0015); needs `scripts/fetch-name-model.sh` |
| `springdoc.*.enabled` (`SPRINGDOC_ENABLED`) | true | Swagger UI at `/api/v1/docs` and the OpenAPI spec |
| `prahari.providers.gemini/groq.enabled/api-key` (`GEMINI_ENABLED`, `GEMINI_API_KEY`, `GROQ_...`) | off | Real providers |
| route models (`GEMINI_MODEL`, `GROQ_MODEL`) | `gemini-flash-latest` / `openai/gpt-oss-20b` | Upstream model names |
| `prahari.routes` | see below | Alias chains |
| `prahari.demo.enabled` / `real-calls-per-day` / `retention-days` (`PRAHARI_DEMO_ENABLED`, `PRAHARI_DEMO_REAL_CALLS_PER_DAY`) | true / 50 / 7 | Demo. `false` closes the demo sign-in and scenarios, and leaves the Playground to signed-in users |
| `prahari.ask.enabled` / `model` / `answers-per-day` (`PRAHARI_ASK_ENABLED`, `PRAHARI_ASK_MODEL`, `PRAHARI_ASK_ANSWERS_PER_DAY`) | true / `prahari/smart` / 200 | Ask Prahari; without a real provider behind the alias it only searches |
| `prahari.request-log-retention-days` (`PRAHARI_REQUEST_LOG_RETENTION_DAYS`) | 30 | Log retention |
| `prahari.audit-retention-days` (`PRAHARI_AUDIT_RETENTION_DAYS`) | 180 | Audit-event retention |
| `prahari.bootstrap.admin-email/admin-password/print-dev-key` (`PRAHARI_ADMIN_EMAIL`, `PRAHARI_ADMIN_PASSWORD`, `PRAHARI_PRINT_DEV_KEY`) | empty / empty / false | Owner account and dev key printing |

Default routes:

```yaml
prahari:
  routes:
    "[prahari/fast]":
      - { provider: simulated-primary, model: sim-primary }
      - { provider: simulated-fallback, model: sim-fallback }
    "[prahari/smart]":
      - { provider: groq,   model: ${GROQ_MODEL:openai/gpt-oss-20b} }
      - { provider: gemini, model: ${GEMINI_MODEL:gemini-flash-latest} }
      - { provider: simulated-primary, model: sim-primary }
```

With no Gemini or Groq key, `prahari/smart` falls through to `simulated-primary`. With either
key, the simulated entry is dropped from that chain by `ProviderRegistry`.

### Key takeaways

- Secrets and provider keys come from the environment; everything else has a safe default.
- Routes are configuration; adding an OpenAI-compatible provider needs no code.

---

## 8. Frontend LLD

Stack: React 19, React Router, TanStack Query, Zod, Tailwind 4, Recharts, Vite, TypeScript
(`frontend/package.json`).

### 8.1 Routing (`frontend/src/router.tsx`, `lazyPages.ts`)

| Path | Layout | Page | Notes |
|---|---|---|---|
| `/` | `PublicLayout` | `LandingPage` | Loaded eagerly. Entrances replay on every pass (`components/motion/`). `GateJourney` moves one request through the eight gates as the page scrolls past, and each gate can be clicked. With reduced motion, content shows at once. `VideoTour` (`/#tour`) plays the 6-minute tour with clickable chapters |
| `/demo` | `PublicLayout` | `DemoPage` | Runs the three scenarios |
| `/docs` | `PublicLayout` | `DocsPage` | |
| `/guide` | `PublicLayout` | `GuidePage` | User guide, rendered from `src/content/user-guide.md`; `?pdf` is the version printed to PDF |
| `/login` | `PublicLayout` | `LoginPage` | Supports `?demo=1` (auto demo sign-in) and `?next=/app/...` (validated against `^/app(/[\w-]*)*$`) |
| `/app` | `AppLayout` | `OverviewPage` | |
| `/app/requests` | `AppLayout` | `RequestsPage` | |
| `/app/requests/:id` | `AppLayout` | `RequestDetailPage` | `:id` is the log row UUID or the `req_...` request ID |
| `/app/keys` | `AppLayout` | `KeysPage` | |
| `/app/policies` | `AppLayout` | `PoliciesPage` | |
| `/app/playground` | `AppLayout` | `PlaygroundPage` | |
| `*` | | `NotFoundPage` | |

Every page except the landing page is `React.lazy`-loaded and wrapped in `Suspense` with a
skeleton. `AppLayout` calls `useMe()`; while pending it shows skeletons. Only a 401 (no user)
redirects to `/login`. A 5xx or network error is retried with backoff for about 3 minutes, so a
sleeping backend never signs a user out; if it still fails, the page shows an error with a retry
button. `AppLayout` also renders `WakeUpBanner`, which pings `/api/v1/auth/options`, shows "The
free-tier backend is waking up" after 2.5 s, retries for up to 180 s, and reloads every query
once the backend answers after a slow start. A VIEWER sees a "Sign in as admin" button: it
logs out and navigates to `/login?next=<current path>`.

`PublicLayout` calls `useMe()` too. Its header links to `/login` ("Sign in") when signed out
and to `/app` ("Dashboard") when signed in. It also wraps every public page in `AskAiProvider`,
which adds the "Ask Juno about Prahari" header button, the mobile dock button and the Cmd/Ctrl+K
shortcut. On `/login` all three are off (`enabled={false}`), and an
open panel closes. Below the `lg`
width the header links are hidden, and `MobileDock`, a floating bar at the bottom, shows Demo,
Tour, Ask Juno, Docs and Sign in (or Dashboard). The user guide link is then in the footer.
Both layouts set the tab title per page (`usePageTitle`) and start with a "Skip to content" link.

### 8.2 API client (`frontend/src/lib/api.ts`)

```text
request(method, path, schema, body?):
    headers = Accept: application/json (+ Content-Type when there is a body)
    if method != GET:
        ensureCsrf()                       // if no XSRF-TOKEN cookie, GET /api/v1/auth/csrf once (memoised promise)
        headers["X-XSRF-TOKEN"] = decodeURIComponent(cookie XSRF-TOKEN)
    response = fetch(path, credentials: "same-origin")
    if not ok: throw ApiError(status, problem.detail ?? problem.title ?? statusText, problem.code)
    if 204: return schema.parse(undefined)
    return schema.parse(await response.json())   // Zod: contract drift fails loudly
api = { get, post, put, delete }
```

Rules from `CLAUDE.md`: call the API only through `api.ts`, and Zod-parse every response.

### 8.3 Schemas (`frontend/src/lib/schemas.ts`)

Zod mirrors of the backend records: `MeSchema`, `AttemptSchema` (outcome enum
`success|failed|skipped|rejected`), `CacheOutcomeSchema`
(`exact|semantic|miss|guard_blocked|bypass`), `RequestSummarySchema`, `RequestPageSchema`,
`RequestDetailSchema`, `MetricsSummarySchema`, `PointSchema`, `PeriodUsageSchema`, `KeySchema`,
`CreatedKeySchema`, `PolicySchema` (with `PiiTypes`), `AuditEventSchema`, `DemoStepSchema`,
`DemoTraceSchema`, `DemoModelSchema`, `AuthOptionsSchema`, `PiiStatusSchema`, `AskSourceSchema`, `AskReasonSchema`,
`AskAnswerSchema`, `AskSearchSchema`, `AskStatusSchema`. `LiveEventSchema` lives in the live-events hook.

### 8.4 Auth flow with CSRF (`frontend/src/auth/useAuth.ts`)

```mermaid
sequenceDiagram
  participant UI as LoginPage
  participant API as lib/api.ts
  participant S as Backend
  UI->>API: useLogin.mutate(email, password)
  API->>API: no XSRF-TOKEN cookie yet
  API->>S: GET /api/v1/auth/csrf
  S-->>API: Set-Cookie XSRF-TOKEN
  API->>S: POST /api/v1/auth/login with X-XSRF-TOKEN header
  S-->>API: 200 Me + Set-Cookie prahari_session
  API-->>UI: Me (Zod parsed)
  UI->>UI: queryClient.setQueryData me, navigate to next
```

- `useMe` queries `/api/v1/auth/me`; a 401 resolves to `null` (signed out), not an error.
- `useLogin` / `useDemoLogin` post and put the returned `Me` into the query cache.
- `useLogout` posts, then clears the whole query cache.
- `useDemoEnabled` reads `/api/v1/auth/options`. It is false only when the server says so, so the
  demo button stays while the backend wakes up.
- `canWrite` from `Me` hides write buttons for viewers; the server enforces it anyway.

Global query defaults (`main.tsx`): `staleTime` 15 s, no refetch on window focus, retry up to 2
times only for network errors and 5xx (never for 4xx).

### 8.5 Live events hook (`frontend/src/hooks/useLiveEvents.ts`)

```text
connect():
    source = new EventSource("/api/v1/events/stream", withCredentials)
    on "ready":   attempt = 0; status = live
    on "request": parse with LiveEventSchema (ignore if invalid);
                  keep the newest 20 events;
                  schedule one invalidation of the given query keys within 5 s (coalesced)
    on error:     close; status = reconnecting; retry after min(30 s, 1 s × 2^attempt)
cleanup on unmount: close source, clear timers
```

`OverviewPage` calls `useLiveEvents([['metrics']])`, so new events refresh the summary and
time-series queries at most every 5 s, instead of on every event. `RequestsPage` calls
`useLiveEvents([['requests']])`, so the table refreshes the same way.

### 8.6 Pages

| Page | Data | Behaviour |
|---|---|---|
| `OverviewPage` | `metrics/summary`, `metrics/timeseries` for a range (1h/24h/7d), live events | Stat cards, Recharts time series, live feed linking to request details |
| `RequestsPage` | `useInfiniteQuery` over `/api/v1/requests` with `getNextPageParam = nextCursor`; filters model, status, cache; live events | Table, refreshed within 5 s of new requests; click opens detail |
| `RequestDetailPage` | `/api/v1/requests/{id}` | Summary, attempts (fallback chain), `StageWaterfall` of `stageTimings`, redacted prompt/response if stored, and what the output guard did |
| `KeysPage` | `/api/v1/keys`, `/api/v1/policies` | Create, rotate, revoke, edit budget; shows the plaintext key once in a dialog with a copy button |
| `PoliciesPage` | `/api/v1/policies`, `/api/v1/audit-events`, `/api/v1/demo/models`, `/api/v1/pii/status` | Create/edit policies, purge cache, audit list |
| `PlaygroundPage` | `/api/v1/demo/models`, `POST /api/v1/demo/playground` | Sends a message through the **demo** endpoint (demo tenant's key), shows the step trace |
| `DemoPage` | `POST /api/v1/demo/scenarios/{cache,pii,outage}/run` | Step-by-step traces. One call runs the whole scenario; `components/demo/` turns the trace into a guided walkthrough: the plan before the run (`story.ts` `PLANS`), then each row revealed after its measured latency (`usePlayback`, skipped with reduced motion), plain-language headlines, routes, and a results summary |
| `LoginPage` | `useLogin`, `useDemoLogin`, `useDemoEnabled` | Email/password or "Continue as demo viewer (read-only)", hidden when the demo is off. An eye button shows or hides the password; submitting hides it again |
| `GuidePage` | `src/content/user-guide.md`, bundled at build time | `lib/guide.ts` splits it into chapters; `hooks/useActiveSection.ts` highlights the current one; a button downloads the PDF |
| `AskAiProvider` (in `PublicLayout`) | `/api/v1/ask/status`, `POST /api/v1/ask/search`, `POST /api/v1/ask` | `components/ask/AskAi`: header button (`AskAiButton`), the `MobileDock` button below `lg` and Cmd/Ctrl+K open a right-side panel (full screen on phones, page scroll locked there). `AskChat`, its content, is a lazy chunk mounted only while open, so closing ends the conversation; Escape or the close button returns focus. The chat: suggested questions, a thread of turns each answered on its own, client-timed "searching / writing" steps, the answer rendered as text (never HTML) with numbered citation buttons that scroll to their source, cited sources first and the rest behind "more related sections", a copy button and the gateway trace pill. When `/status` says written answers are off it calls `/search` instead and says so. Without a written answer (no model, quota, unavailable, uncited) it quotes the top source's excerpt as the best match; not for off-topic or not-in-docs replies, where the closest passage would mislead |

### Key takeaways

- One fetch wrapper handles CSRF, errors and validation for every call.
- The live feed only triggers coalesced refetches; it never replaces the source of truth.

---

## 9. The PaySetu chatbot's server function

Files: `examples/paysetu-support/server/chat.ts` (logic), `api/chat.ts` (Vercel Function),
`vite.config.ts` (the same handler as dev middleware), `shared/types.ts`, `src/describe.ts`.

```text
POST /api/chat (api/chat.ts):
    visitor (x-real-ip) over 8 messages/minute or 60/day → 429 visitor_rate_limited, Retry-After
        (server/visitorLimit.ts; counts in the warm instance's memory, not global)
    body text > 64 Ki characters (JavaScript `length`, UTF-16 units) → 413 too_large
    invalid JSON → 400
    result = handleChat(body, process.env); respond with cache-control: no-store

handleChat(input, env, fetchImpl?):
    parse with ChatRequestSchema:
        messages: 1..60 of {role: user|assistant, content: trimmed 1..4000 chars}, last role = user,
        customer messages ≤ 2000 chars; then keep the latest 20 messages and at most 12,000
        characters, starting with a customer message (shared/history.ts)
        invalid → 400 invalid_request
    missing PRAHARI_BASE_URL or PRAHARI_API_KEY → 500 not_configured
    client = new OpenAI({ baseURL: PRAHARI_BASE_URL, apiKey: PRAHARI_API_KEY, timeout: 55 s, maxRetries: 0 })
    { data, response } = client.chat.completions.create({
        model: PRAHARI_MODEL or "prahari/smart", temperature: 0.2, max_tokens: 400,
        messages: [system SYSTEM_PROMPT, ...conversation] },
        { headers: { "x-prahari-show-redacted": "true" } }).withResponse()
    reply = first choice content, trimmed (or a fallback sentence)
    return 200 { ok: true, reply, meta: parseMeta(response.headers, latency, env) }
  on OpenAI.APIConnectionTimeoutError: 504 upstream_timeout, "Our assistant is waking up…"
  on OpenAI.APIError e with status 502..504 and no x-prahari-request-id (hosting proxy, backend
    still starting): 503 upstream_unavailable, "Our assistant is waking up…"
  on OpenAI.APIError e:
    meta = parseMeta(e.headers) if present; log status, code, request id (never content)
    return (e.status == 429 ? 429 : 502) { ok: false, error: friendlyError(status, code), code, meta }
  on other error: 502 with a generic message
```

`parseMeta` turns `x-prahari-*` headers into `GatewayMeta` (`requestId`, `cache`, `similarity`,
`provider`, `redactions`, `redactionTypes` parsed from `AADHAAR=1,PAN=1`, `costInr`,
`fallbacks`, `latencyMs`, `sentToAi` (decoded from `x-prahari-redacted-prompt`),
`sentToAiTruncated`, `dashboardUrl`). `friendlyError` maps `insufficient_quota`, 429,
`pii_blocked`, 401/403 and everything else to customer-safe text. `src/describe.ts` turns the
meta into the side panel's plain-language "stories".

`dashboardUrl` is built as `/login?demo=1&next=/app/requests/<x-prahari-request-id>`. The
login page signs the visitor in as the demo viewer and then opens that request's detail page.
`GET /api/v1/requests/{id}` accepts either the log row's UUID (used by links inside the
dashboard) or the public `req_...` request ID (used by this link and by anyone copying the
`x-prahari-request-id` header); the `req_` form is looked up through the indexed `request_id`
column. Both are scoped to the caller's tenant.

**Browser side.** `src/App.tsx` lays out three columns: the "Chats" sidebar
(`src/ChatSidebar.tsx`), the chat, and the Prahari panel (`src/Inspector.tsx`). Below 1280 px
(Tailwind `xl`) the sidebar becomes a drawer. The sidebar has New chat, the current chat, up to
10 past chats (`MAX_PAST_CHATS`) with a delete button each, Clear all, and the theme toggle.
`src/chatStorage.ts` keeps the current chat in `sessionStorage` under `paysetu-chat-v1` and past
chats under `paysetu-past-chats-v1` (`loadChat`, `saveChat`, `loadPastChats`, `savePastChats`,
`archiveChat`). `archiveChat` puts a chat at the top, skips empty chats and keeps at most 10.
The Prahari panel has two tabs: "This answer" (one full card with Older/Newer stepping) and
"All answers" (one line per answer).

### Key takeaways

- The integration really is one line (`baseURL`); everything else is ordinary app code.
- The key lives only on the server; the browser sees replies and headers-derived metadata.

---

## 10. Testing strategy and CI

### 10.1 Backend tests (`backend/src/test/java/ai/prahari/`)

| Test class | Kind | Covers |
|---|---|---|
| `pii/ChecksumsTest` | unit | Verhoeff catches every single-digit change and adjacent swap; Luhn on known test cards |
| `pii/PiiDetectorTest` | unit | Each type; look-alikes rejected (bad checksum, Aadhaar starting 0/1, phone in a longer run, bad PAN holder type); email not also UPI; GSTIN whole and PAN-inside-bad-GSTIN; phone variants; NBSP in Aadhaar; dense input stays fast; numbers labelled Aadhaar masked without the checksum (12 or 16 digits), unlabelled or distant ones not; cards, Aadhaar numbers and UPI IDs next to dates, phones, CVVs or `:-` |
| `pii/PiiCoverageTest` | unit | Labelled account numbers found, unlabelled or invalid ones not, and a labelled account wins over an Aadhaar-shaped number; addresses ending in a PIN code (multi-line too) found, PIN codes in prose not; deny-list terms whole-word, any case, quoted, only when `CUSTOM` is on; new types round-trip through redaction; every type name fits the placeholder bound; many PIN codes stay fast |
| `pii/SecretDetectorTest`, `pii/MaskCliTest` | unit | Credentials found by label and by shape; prose, code and references left alone; cut-off private keys; opt-in; exact restore; hostile input stays fast; the command's options, files and errors |
| `pii/NameSpansTest`, `pii/LoadingNameFinderTest`, `pii/NameRedactionTest` | unit (fake model) | Truecasing keeps length; chunks cover the text, cut at whitespace, never split a surrogate pair; name words joined across dots; honorifics, Hinglish particles, `'s` and full stops trimmed, initials kept; fail closed while loading, after a failed load and when one call fails; results cached; `[PERSON_n]` placeholders restore; an email or deny-listed term wins over a name; the model is never called unless `PERSON` is on |
| `pii/OnnxNameModelTest` | unit + real model (skipped without `scripts/fetch-name-model.sh`) | Person labels read from `config.json`; code-point to UTF-16 mapping; with the model: a name found and ordinary words not, an emoji before a name, all-lowercase chat, a name past the 512-token window, a piece over 512 tokens split |
| `common/NativeCallPoolTest` | unit | Runs on a platform thread; runtime exceptions pass through, checked ones are wrapped; timeout; fails fast when thread and queue are full |
| `pii/RedactionSessionTest` | unit | Stable numbering across messages; restore; unknown placeholders untouched; regex-special values; counts never contain values; typed placeholders never restored; phone formats share a placeholder; indexes above 4 digits |
| `pii/StreamingRestorerPropertiesTest` | property (jqwik) | Any chunking gives identical output; split placeholder held then restored; a `[` that cannot become a placeholder is not held |
| `cache/CacheKeysTest` | unit | Whitespace, system prompt, output params, alias, content parts, indentation, images, names and tool calls, missing temperature, eligibility reasons |
| `cache/EntityFingerprintTest` | unit | Amounts, separators, names, negation, IDs and dates, placeholders/emails/URLs, case, entity order, scale words and units, currencies, neutral units |
| `cache/ContentGuardTest` | unit (parameterised) | Swapped modifiers conflict; paraphrases pass; echoed missing name; nulls |
| `cache/ResponseCacheTest` | unit | Emoji-only prompt, NaN similarity, swapped modifier with equal fingerprints, long prompts exact-only, vectors tagged with model |
| `provider/OpenAiCompatibleProviderTest` | contract (WireMock) | Success and usage; 429 with Retry-After; 5xx; 400 not retryable; timeouts; connection refused; SSE parsing; rejected stream; in-band errors; stream without `[DONE]`; stalled body; idle timeout; max duration; 401/404 retryable; invalid chunk retryable |
| `provider/RoutingServiceTest` | unit | Primary + model rewrite; fallback; no fallback on 4xx; all fail → 503; breaker opens and skips; 4xx does not trip breaker; unknown alias 404; stream fallback on first chunk/pull; mid-stream failure recorded; completed stream success; upstream auth failure → 502; no provider details leak; adapter bug releases permission |
| `common/ClientIpResolverTest`, `common/SecretsCheckTest` | unit | Trusted hops and spoofing; production secret rules |
| `embedding/LocalOnnxEmbeddingProviderTest` | unit | Mean pooling uses only the tokens the mask keeps; all-padding input gives zero, not NaN |
| `gateway/StoredContentLimitsTest` | unit | Stored text cut at 8,000 characters and marked; never splits a surrogate pair; masking before truncation |
| `tenancy/MaskEmailTest` | unit | Logged admin email keeps the first letter and the domain |
| `observability/LiveEventsTest` | unit | Stalled subscriber does not block; first event on the calling thread; tenant isolation; content-free payload; per-tenant cap; heartbeats and dead connections; stop ends streams |
| `arch/ArchitectureTest` | ArchUnit | Rules in section 1 |
| `integration/PiiNeverLeavesIntegrationTest` | Testcontainers + WireMock provider | The exact HTTP body the provider receives (JSON and streaming, history included) holds placeholders and no raw Aadhaar, labelled Aadhaar, PAN, card, phone, UPI or email; the caller gets values back; `x-prahari-redacted-prompt` equals what was sent and only appears when asked; a bank account, an address and a deny-listed term never reach the provider either; a policy with `PERSON` while name detection is off gets `503 pii_detector_unavailable` and the provider receives nothing |
| `integration/GatewayIntegrationTest` | Testcontainers | Exact hit; `no-store`; PII restored but never stored; streaming restore and `[DONE]`; streamed answer cached and replayed; 401 before body; revoked key; OpenAI-shape 4xx; 429 + Retry-After; budget exhausted; actual-cost charge; BLOCK; client can only tighten PII mode; `/v1/models` |
| `integration/GatewayHardeningIntegrationTest` | Testcontainers | 413 without buffering; `n` > 1 names the param; tool-call args restored and redacted in history; streamed tool args restored before finish; disconnects logged 499 and settled; cache failure falls through; ALLOW never writes raw PII to cache; partial-PII policy |
| `integration/ConcurrencyIntegrationTest` | Testcontainers | Parallel reservations never overspend; settle/release; parallel rate limit admits only capacity |
| `integration/BudgetHardeningIntegrationTest` | Testcontainers | Settle after sweep still records spend; sweeper spares live holds; remove/re-add limit keeps spend; real models priced, unpriced never free |
| `guard/OutputGuardTest` | unit | Phrases masked in any case and as whole words only; line breaks and up to four spaces between words still match; fullwidth letters folded; the longer phrase wins; placeholders untouched; `REPLACE` swaps the answer (own text or default); phrases are quoted, not regex |
| `guard/StreamingOutputGuardTest` | unit (randomised) | 200 runs of random chunk splits over tricky answers give exactly the same text and hit count as guarding the whole answer; `REPLACE` stops right before the first phrase; a surrogate pair is never split; hold-back stays small |
| `integration/OutputGuardIntegrationTest` | Testcontainers + WireMock provider | `MASK` on a complete answer and on a stream with a phrase split across chunks, with the user's phone still restored; `x-prahari-output-guard` and the log columns; `REPLACE` gives the safe reply with `content_filter`, and a stream ends at the phrase; the cache keeps the provider's text, so one policy's hit is guarded and another's is not; a policy without phrases changes nothing |
| `integration/AdminApiIntegrationTest` | Testcontainers | 401s; problem details; CSRF on login and demo sign-in; spoofed X-Forwarded-For; account lock across IPs; logout revokes copied cookies; suspended tenant; key creation needs CSRF; revoke is immediate; rotation keeps spend; viewer read-only; tenant isolation; cursor pagination; demo scenarios end to end; `network-check` for admins only; `PERSON` refused while name detection is off, and `/api/v1/pii/status` says `OFF`; output rules stored and cleaned, absent rules mean no guard, too-long safe reply and unknown action refused; built-in key names reserved, built-in keys rotate but cannot be revoked, start-up survives duplicate names |
| `integration/LiveEventsIntegrationTest` | Testcontainers | Dashboards get content-free summaries; extra streams get 429 |
| `integration/MaintenanceJobsIntegrationTest` | Testcontainers | Purges audit events past their retention; the hourly reset follows a rotated demo key and leaves other keys alone |
| `integration/DemoDisabledIntegrationTest` | Testcontainers | With the demo off: no demo sign-in or scenarios, old demo sessions stop, an admin keeps the model list and Playground |
| `integration/NameDetectionIntegrationTest` | Testcontainers + WireMock provider | Names masked and restored, also in streams; policies without `PERSON` never call the model; cache entries with raw and masked names never mix |
| `integration/AskPrahariIntegrationTest` | Testcontainers + WireMock provider | Status, search and input limits; cited answer through the gateway with the `docs-bot` key; refused and uncited replies; a rotated key is found again; provider failure still returns sources |
| `ask/DocsSearchTest`, `ask/AskServiceTest`, `ask/ExcerptsTest`, `ask/DocEmbeddingRepositoryTest` | unit | Bundle integrity; keyword and hybrid ranking; off-topic check; citation and refusal handling; excerpts; vector text format |
| `integration/RequestLogWriterIntegrationTest` | Testcontainers | Bad row does not drop the batch; NUL stripped; stop writes everything accepted; stops after the web server |
| `evals/CacheEvalTest`, `evals/PiiEvalTest`, `evals/NameEvalTest`, `evals/AskEvalTest` | eval (tag `eval`, needs `PRAHARI_EVALS=true`) | Write `evals/results/*.md` |

`integration/IntegrationTestBase` starts one shared Spring context on a random port with the
**hashing** embedder and a pgvector container (`TestcontainersConfiguration`), so all
integration classes reuse it. Synthetic Aadhaar `2345 6789 0124` passes Verhoeff.

### 10.2 Frontend and example tests

- Dashboard (78 tests): `frontend/src/pages/__tests__/` (`LoginPage`, `DemoPage`, `GuidePage`),
  `frontend/src/pages/app/__tests__/` (`KeysPage`, `OverviewPage`, `PoliciesPage`,
  `RequestsPage`), `frontend/src/layouts/__tests__/` (`AppLayout`, `PublicLayout`), and under
  `frontend/src/components/`: `ask/` (`AskAi`, `AskChat`), `demo/` (`story`), `landing/`
  (`GateJourney`, `InspectionSlip`, `VideoTour`) and `motion/` (`Reveal`). Vitest + Testing
  Library with mocked fetch.
- PaySetu (38 tests) in `examples/paysetu-support/src/__tests__/`: `server.test.ts` (handler
  with a mocked Prahari), `visitorLimit.test.ts`, `chatStorage.test.ts`, `describe.test.ts`,
  `ReplyText.test.tsx` (bold, code and lists in replies) and `App.test.tsx` (UI).

### 10.3 CI (`.github/workflows/`)

| Workflow / job | Steps |
|---|---|
| `ci.yml` → **Backend (build, tests, coverage)** | JDK 21; check that the Ask Prahari docs bundle is current; fetch the embedding model and the name model; `./mvnw -B verify` (unit + Testcontainers integration + JaCoCo); upload reports |
| `ci.yml` → **Frontend (types, lint, tests, build)** | Node 22; `npm ci`; `tsc --noEmit`; `oxlint`; Vitest; build |
| `ci.yml` → **Example chatbot (types, tests, build)** | `npm ci`; Vitest; build |
| `ci.yml` → **Docker image** | After backend; builds `backend/Dockerfile` without pushing |
| `ci.yml` → **Secret scan** | gitleaks CLI over full history |
| `codeql.yml` → **Analyze (java-kotlin)**, **Analyze (javascript-typescript)** | On PRs, pushes to main, and weekly; branch protection requires these names |
| `keepalive.yml` | Every 10 min, pings `$BACKEND_URL/livez` if the variable is set |

Evals and the load test are run by hand and their reports committed.

### Key takeaways

- Logic is unit- and property-tested; SQL and wiring are tested against real Postgres.
- Evals measure quality separately and are not part of the normal build.

---

## 11. Guided exercise: trace one request through the code

Open the files side by side and follow a non-streaming request with an Aadhaar number:

```bash
curl -s http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer pk_live_..." -H "Content-Type: application/json" \
  -d '{"model":"prahari/fast","messages":[{"role":"user","content":"My Aadhaar is 2345 6789 0124. How do I update KYC?"}]}' -D -
```

1. **Edge.** `gateway/web/ChatCompletionsController.chatCompletions`: find `Ids.newRequestId()`,
   `MDC.put`, and the `x-prahari-request-id` header. Note that `apiKeys.authenticate(bearer(...))`
   runs *before* `readBody`. Why? (Answer in the code comment.)
2. **Auth.** `tenancy/ApiKeyService.authenticate`: length check (48), `hash(...)` (HMAC with the
   pepper), `principalCache`, `keys.findByPrefix`, `MessageDigest.isEqual`, `usable`. What happens
   for a revoked key cached 5 seconds ago on another instance?
3. **Body.** Back in the controller: `readBody` (reads at most 1 MiB + 1 byte), `parse`,
   `ClientOptions`, then `gateway.handle(ctx, null, principal, body, client, new ServletStreamSink(...))`.
4. **Pipeline.** `gateway/GatewayService.handle`: list the `ctx.time(...)` stage names in order.
5. **Validate.** `GatewayService.validate`: alias exists (`routing.hasAlias`), allowed by
   `policy.allowsModel`, `n` check, `ctx.request = body.deepCopy()`.
6. **Rate limit.** `GatewayService.enforceRateLimits` → `ratelimit/RateLimiter.tryAcquire`. Read
   the upsert. Which bucket keys are used?
7. **Redact.** `GatewayService.redact` → `pii/RedactionSession.redact` →
   `neutralizePlaceholders` → `pii/PiiDetector.detect` → `Checksums.verhoeffValid`. What does
   `ctx.request`'s message look like now? (`My Aadhaar is [AADHAAR_1]. How do I update KYC?`)
8. **Cache.** `GatewayService.lookupCache`: eligibility (`CacheKeys.ineligibilityReason`),
   `mayHoldRawPii`, then `cache/CacheKeys.of` and `cache/ResponseCache.lookup`. On a first run,
   follow `CacheRepository.findExact`, then `findNearest`. What is `ctx.lookup.outcome()`?
9. **Budget.** `GatewayService.reserveBudget` → `routing.primaryTarget` →
   `budget/PricingService.costInr` → `budget/BudgetService.reserve` → `holdOn`. The demo key has
   ₹50/day: which SQL statement could throw `insufficient_quota`?
10. **Provider.** `GatewayService.callNonStreaming` → `provider/RoutingService.chat` → `execute`:
    breaker permission, `payload.put("model", target.model())`,
    `provider/SimulatedProvider.chat` → `answerFor` (which branch matches "kyc"?).
11. **Settle.** `GatewayService.settle` → `BudgetService.settle`: why is the reservation row
    deleted first?
12. **Store.** `GatewayService.maybeStore` → `ResponseCache.store` → `CacheRepository.insert`.
    Which text is stored: the placeholder version or the real one?
13. **Output guard.** `GatewayService.guardReply` → `guard/OutputGuard.apply`. Why does it run
    after the store and before the restore?
14. **Restore.** The `ctx.time("restore", ...)` block in `callNonStreaming`:
    `RedactionSession.restore` on content and tool-call arguments.
15. **Headers.** `GatewayService.headers`: predict every `x-prahari-*` header for this request.
16. **Finish.** `GatewayService.finish`: Micrometer counters, the `RequestLogEntry` (is the prompt
    text included for the demo key? check `storeContent`), `RequestLogWriter.submit`,
    `LiveEvents.publish`.
17. **Async.** `observability/RequestLogWriter.loop` → `writeSafely` → `write`. Then open the
    dashboard: `frontend/src/pages/app/RequestsPage.tsx` → `RequestDetailPage.tsx` →
    `components/charts/StageWaterfall.tsx`, and match each bar to a `ctx.time` stage.
18. **Repeat.** Send the same curl again. Which stages are now missing from the waterfall, and
    what is `x-prahari-cache`? Now change only the Aadhaar number to another Verhoeff-valid
    value. Why is it still an exact hit, and why does the answer show the *new* number?
19. **Stream it.** Add `"stream": true` and trace `GatewayService.callStreaming` and
    `RoutingService.stream` (the `Primed` first chunk). Where would a mid-stream failure be
    reported, and with what HTTP status in the log?

If you can answer every question in this list from the code, you understand Prahari end to end.

### Key takeaways

- One method (`GatewayService.handle`) is the spine; every other class hangs off one of its stages.
- The tests named in section 10 are the fastest way to see each stage's edge cases in action.
