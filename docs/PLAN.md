# Prahari AI — Product & Engineering Plan

> **Prahari AI: the guard between your app and the LLM.**
> An OpenAI-compatible LLM gateway that cuts AI bills, stops personal-data leaks, and survives provider outages. Teams change one line (the base URL) and every LLM call is protected.

Status: Draft v1 · Owner: Jeevan Allu · Date: 2026-12-10

> **Status vs plan (updated 2026-12-11, as of PR #16).** This is the original plan and is kept as written. The built system differs in the places listed below; [ARCHITECTURE.md](ARCHITECTURE.md) and the ADRs describe what exists.
>
> - **Pipeline stages** are private methods of `GatewayService` (`validate`, `enforceRateLimits`, `redact`, `lookupCache`, `reserveBudget`, ...), each timed with `ctx.time(...)`, not one class per stage.
> - **CI** (`.github/workflows/ci.yml`) runs backend build and tests with a JaCoCo *report* (no coverage gate), frontend type check, lint, tests and build, the example chatbot's tests and build, a Docker image build, and gitleaks. There is no SDK-compatibility job and evals do not run in CI: they run by hand (`PRAHARI_EVALS=true`) and their reports are committed in `evals/results/`.
> - **keepalive.yml** pings `/livez` (not `/actuator/health`), and only when the `BACKEND_URL` repository variable is set.
> - **Health and metrics:** `/livez` and `/readyz` are public on the main port; all actuator endpoints, including health, are on the internal management port 9091.
> - **Frontend tooling:** oxlint is used instead of ESLint and Prettier. There are no Playwright end-to-end tests; frontend tests use Vitest and Testing Library.
> - **Error envelope** also includes `param`: `{"error":{"message","type","param","code"}}`.
> - **Targets vs measured** (k6 on one laptop with the simulated provider, `loadtest/results/local-2026-12-10.md`, measured before PR #15): throughput was 218 req/s average (target ≥ 300). Gateway overhead p95 was 32 ms on exact hits and 207 ms (p50 61 ms) on cache misses with semantic lookup, from a small sample of 32 misses (target ≤ 40 ms). Neither throughput nor miss-overhead target was met on that laptop; the per-stage means point at the database-bound stages (cache lookup 10.4 ms, rate limit 9.7 ms).
> - **Rate limiting** is a hand-written SQL token bucket in Postgres (one atomic upsert per check, ADR-0006), not Bucket4j.
> - **Provider errors and timeouts:** 401/402/403/404 from a provider are retryable configuration faults (fallback, then `502` if the chain ends on one); 408, 429, 5xx, timeouts and connection errors are retryable; other 4xx return at once. Timeouts are connect 3 s, whole call 60 s, stream idle 30 s and stream total 5 min. There is no bulkhead or Resilience4j time limiter.
> - **Not built:** Cloudflare Turnstile, OpenTelemetry/Jaeger tracing, the Gemini embedding option, `providers`/`model_routes` tables (routes live in `application.yml`), a separate `/app/budgets` page (budgets are on the Keys page), generated OpenAPI client types, react-hook-form and shadcn/ui (custom primitives in `frontend/src/components/ui`), Playwright end-to-end tests, and `CHANGELOG.md`. Mockito is used in only one test (`ResponseCacheTest`); the rest use real objects and a real Postgres. Tests run on JUnit Jupiter 6, not JUnit 5.
> - **Admin API** differs from the sketch in section 8:
>
>   | Plan | Built |
>   |---|---|
>   | `DELETE /api/v1/keys/{id}` | `POST /api/v1/keys/{id}/revoke` |
>   | `/keys/{id}/budgets` | `PUT /api/v1/keys/{id}/budget` |
>   | (not planned) | `POST /api/v1/keys/{id}/rotate`, `PUT /api/v1/keys/{id}/policy`, `PUT /api/v1/policies/{id}`, `GET /api/v1/auth/csrf` |
>   | playground `real=true` | the chosen model alias decides simulated vs real |
>
> - **Response headers (FR-15)** are a superset of the plan: `x-prahari-cache` (`miss`, `exact`, `semantic`, `guard_blocked`, `bypass`), `x-prahari-cache-similarity`, `x-prahari-redactions`, `x-prahari-redaction-types`, `x-prahari-provider`, `x-prahari-fallbacks`, `x-prahari-cost-inr`, `x-prahari-request-id`.
> - **Metrics:** stage timings are `prahari_stage_duration_ms` (milliseconds, not seconds); `prahari_fallbacks_total` has no `reason` tag. See ARCHITECTURE.md for the full list.
> - **API key format:** `pk_live_` + an 8-character lookup id (the stored 16-character prefix) + a 32-character base62 secret; only an HMAC-SHA-256 of the whole key is stored.
> - **Local stack:** `docker compose -f deploy/docker-compose.yml up` starts only Postgres; the app needs `--profile app` (and `--profile observability` for Prometheus and Grafana).
> - **Evals** (`evals/results/`): the cache set has 342 labelled pairs plus 36 held-out pairs (plan: ~300); the shipped threshold 0.90 was chosen from the sweep. The PII set has 674 entities plus 150 look-alikes since 2026-12-14 (plan: ~500 strings).
> - **Embeddings (2026-12-11, PR #25; noted 2026-12-12):** Spring AI Transformers was dropped. `LocalOnnxEmbeddingProvider` calls ONNX Runtime and the DJL tokenizer directly, because the Spring AI path did not fit in Render's 512 MB (ADR-0008, update of 2026-12-11).
> - **Deployed (Dec 2026; noted 2026-12-12):** dashboard and public pages at https://prahari-ai-sigma.vercel.app, PaySetu chatbot at https://paysetu-support.vercel.app, backend on Render free with Neon. `PRAHARI_TRUSTED_PROXY_HOPS` is `4` in production, set from the admin-only `/api/v1/network-check` (PR #29). Runbook: [DEPLOYMENT.md](DEPLOYMENT.md).

---

## 1. Problem

Every company shipping GenAI features hits the same three problems once traffic grows:

| Problem | What it looks like | Cost of ignoring it |
|---|---|---|
| **Runaway cost** | Support bots and copilots answer the same questions repeatedly; every repeat is a paid call. No per-team spend limits. | Surprise bills; finance shuts the feature down. |
| **Personal-data leakage** | Users and agents paste Aadhaar, PAN, phone numbers, UPI IDs into prompts, which are sent to a third-party model provider. | Compliance exposure under India's DPDP Act; customer trust. |
| **Provider outages and rate limits** | One provider has an incident or returns 429s; the feature goes down with it. | Downtime, angry users, on-call pages. |

Each team usually solves these ad hoc inside its own service, inconsistently. A gateway solves them once, centrally, for every app.

### Target users
- **Platform engineer** (installs and operates Prahari, sets policies).
- **App developer** (points their OpenAI SDK at Prahari, gets an API key).
- **Engineering manager / finance** (watches spend, budgets, savings).

### Demo narrative (used on the landing page and in walkthroughs)
"A startup runs an AI support chatbot. Its bill keeps growing, an agent pasted a customer's Aadhaar into the chat, and last week the provider was down for two hours. They switch the base URL to Prahari. Repeat questions are now served from cache, the Aadhaar never leaves the company, and when the primary provider fails the fallback answers automatically."

---

## 2. Goals and non-goals

### Goals (v1)
1. Drop-in **OpenAI-compatible** API (`/v1/chat/completions`, `/v1/models`), streaming and non-streaming, so any OpenAI SDK works unchanged.
2. **Cost control:** exact cache + *safe* semantic cache, per-key budgets in INR, token-bucket rate limits, per-request cost accounting.
3. **Privacy:** Indian-PII redaction with checksum validation, reversible restore in responses (including streaming), and no raw PII stored anywhere by default.
4. **Reliability:** multi-provider routing with fallback, circuit breakers, timeouts, and retry only on retryable errors.
5. **Observability:** a log and metrics for every request: tokens, cost, latency per stage, cache outcome, redactions, provider, fallback reason.
6. **Dashboard + live demo** reachable through one Vercel link, working end to end at zero cost.
7. **Measured quality:** evaluation reports for cache safety and PII accuracy, and a load test with real numbers.

### Non-goals (v1, documented as future work)
- Prompt-injection classifier, MCP server, SSO/SAML, Kubernetes deployment, billing/invoicing, model fine-tuning, multimodal (image/audio) requests, tool-call-aware semantic caching.

---

## 3. Requirements

### 3.1 Functional requirements

| ID | Requirement |
|---|---|
| FR-1 | `POST /v1/chat/completions` accepts the OpenAI request shape; supports `stream: true` (SSE) and `false`. |
| FR-2 | `GET /v1/models` lists the models available to the calling key. |
| FR-3 | Authenticate callers by API key (`Authorization: Bearer pk_...`); keys belong to a tenant and carry a policy. |
| FR-4 | Rate-limit per key (requests/min and tokens/min) using a token bucket; respond `429` with `Retry-After`. |
| FR-5 | Enforce per-key daily and monthly budgets in INR using reserve-then-settle accounting; respond `429` with OpenAI error code `insufficient_quota` when exhausted (the code OpenAI SDKs already understand). |
| FR-6 | Detect and redact PII in request messages: Aadhaar (Verhoeff), PAN, payment cards (Luhn), UPI IDs, IFSC, Indian phone numbers, emails. Policy per key: `redact`, `block`, or `allow`. |
| FR-7 | Restore redacted values in the response for the caller (non-streaming and streaming). |
| FR-8 | Exact-match cache on a canonical request hash. |
| FR-9 | Semantic cache using embeddings and pgvector, with an **entity guard** that refuses hits when numbers, amounts, dates, identifiers or negations differ. |
| FR-10 | Route each model alias to an ordered provider chain; fall back on retryable failures before the first byte is streamed. |
| FR-11 | Circuit breaker per provider; open circuits are skipped by the router. |
| FR-12 | Log every request (redacted), with a per-stage timing breakdown. |
| FR-13 | Admin API + dashboard: tenants, keys (create/rotate/revoke), policies, budgets, request explorer, metrics, live event stream. |
| FR-14 | Public demo: a read-only demo login, three scripted scenarios (cache, PII, outage), and a playground. Uses simulated providers by default; real providers behind a small, abuse-protected quota. |
| FR-15 | Response headers expose gateway decisions: `x-prahari-request-id`, `x-prahari-cache` (`miss`/`exact`/`semantic`), `x-prahari-provider`, `x-prahari-redactions`, `x-prahari-cost-inr`. |
| FR-16 | Per-request override headers: `x-prahari-cache-control: no-store` and `x-prahari-pii-mode` (cannot be looser than the key's policy). |

### 3.2 Non-functional requirements

| Area | Target |
|---|---|
| Gateway overhead | p95 added latency ≤ 15 ms on a cache miss without embedding; ≤ 40 ms with semantic lookup (measured against the simulated provider). |
| Cache hit latency | p95 ≤ 50 ms end to end. |
| Throughput | ≥ 300 req/s sustained on a laptop (k6, simulated provider); numbers published in README. |
| Availability | Survive the failure of any single provider with no client-visible error (non-streaming, and streaming before first byte). |
| Security | OWASP ASVS L1 basics; API keys stored hashed; secrets only via environment; no raw PII persisted by default. |
| Privacy | Cache and logs store only redacted text. |
| Operability | Health/readiness probes, structured JSON logs with request ID, Prometheus metrics, graceful shutdown. |
| Quality | ≥ 80% line coverage on core modules (pipeline, pii, cache, budget, ratelimit); CI must pass before merge. |
| Cost | ₹0 to build, run and demo. |

---

## 4. Architecture

### 4.1 System context

```mermaid
flowchart LR
  subgraph Clients
    A[App using OpenAI SDK]
    R[Recruiter / visitor browser]
  end
  subgraph Vercel
    FE[React SPA<br/>dashboard + demo]
  end
  subgraph Render
    GW[Prahari gateway<br/>Spring Boot]
  end
  DB[(Neon Postgres<br/>+ pgvector)]
  P1[Gemini API]
  P2[Groq API]
  SIM[Simulated providers<br/>in-process]

  R --> FE
  FE -- "/api/* rewrite (same origin)" --> GW
  A -- "/v1/*" --> GW
  GW --> DB
  GW --> P1
  GW --> P2
  GW --> SIM
```

One public entry point for humans: the Vercel URL. Vercel rewrites `/api/*` and `/v1/*` to the Render backend, so the browser sees a single origin (no CORS, cookies work).

### 4.2 Request pipeline (the core of the system)

Every `/v1/chat/completions` request runs through an ordered chain of stages. Each stage is a small class with one job, its own timing span, and its own tests.

```mermaid
flowchart TD
  IN[Request] --> AUTH[1. Authenticate key<br/>resolve tenant + policy]
  AUTH --> VAL[2. Validate + canonicalize request]
  VAL --> RL[3. Rate limit<br/>token bucket]
  RL --> PII[4. PII detect + redact<br/>build restore map]
  PII --> EX[5. Exact cache lookup]
  EX -- hit --> RESTORE
  EX -- miss --> SEM[6. Semantic cache lookup<br/>embed → pgvector → entity guard]
  SEM -- hit --> RESTORE
  SEM -- miss --> BUD[7. Budget reserve<br/>estimated cost]
  BUD --> ROUTE[8. Route + call provider<br/>circuit breaker, timeout, fallback]
  ROUTE --> SETTLE[9. Settle budget with actual usage]
  SETTLE --> STORE[10. Write caches<br/>redacted response only]
  STORE --> RESTORE[11. Restore PII for caller]
  RESTORE --> OUT[Response + x-prahari headers]
  OUT -.async.-> LOG[12. Request log + metrics + live event]
```

**Key ordering decisions (each becomes an ADR):**
- **Redact before cache.** Cache keys and cached responses are built from the redacted prompt, so the cache never holds raw PII and two users with different Aadhaar numbers never share an answer that contains one of them.
- **Cache before budget.** A cache hit costs nothing and must not consume budget or provider quota.
- **Rate limit before PII and cache.** Abuse is rejected cheaply, before any expensive work.
- **Budget reserve before the call, settle after.** Like a card authorization hold: a conditional atomic update reserves the estimated cost, so concurrent requests cannot overspend; the actual cost replaces the reservation when usage is known.
- **Fallback only before the first byte.** Once streaming has started the gateway cannot switch providers without duplicating output; mid-stream failures end the stream with an error event.

### 4.3 Semantic cache design (main differentiator)

Plain semantic caches are unsafe: "Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" embed almost identically. Prahari's cache:

1. **Eligibility.** Only cache when `temperature ≤ 0.3` (configurable), no tools/functions, no `n > 1`, and the key's policy allows caching.
2. **Scope.** Entries are partitioned by tenant, model alias, system-prompt hash, and a hash of all previous turns. Only the final user message is embedded; earlier context must match exactly.
3. **Similarity.** Cosine similarity via pgvector HNSW index; the initial threshold is a placeholder and the shipped default is chosen from the eval's precision/recall curve for the selected embedding model.
   - **Streaming writes.** For streamed responses the gateway accumulates the redacted output and writes the cache entry only after the stream completes successfully.
4. **Entity guard.** Extract a fingerprint from both prompts: numbers, amounts, percentages, dates, times, emails, URLs, identifiers, PII placeholders, negation words (`not`, `no`, `never`, `don't`, `can't`...), and likely proper nouns (capitalized tokens that are not sentence-initial and not in a common-word list), so "Transfer ₹500 to Ravi" never matches "Transfer ₹500 to Sita". A semantic hit is only served when the fingerprints are equal.
5. **TTL and invalidation.** Per-policy TTL (default 24 h); admin can purge per key or per tenant.
6. **Evaluation.** A labelled dataset of ~300 prompt pairs (paraphrases that should hit; near-duplicates with different meaning that must miss). Report precision, recall, and false-hit rate with and without the guard, across thresholds. The report is generated in CI and linked from the README.

### 4.4 PII redaction design

- **Detectors** (each a separate, unit-tested class): Aadhaar (12 digits, not starting with 0/1, Verhoeff checksum), PAN (`[A-Z]{5}[0-9]{4}[A-Z]` with valid 4th-character entity type), card numbers (13–19 digits, Luhn), UPI IDs (`handle@psp` against a known PSP list + generic pattern), IFSC (`[A-Z]{4}0[A-Z0-9]{6}`), Indian mobile numbers (`+91`/`0` optional, starts 6–9), emails.
- **Checksums cut false positives:** a random 12-digit order number is not flagged as Aadhaar.
- **Placeholders:** `[AADHAAR_1]`, `[PAN_1]`... stable within a request, so the model can reason about them. A restore map lives only in memory for the request's lifetime.
- **Streaming restore:** a small buffer holds output that might be the start of a placeholder (e.g. a chunk ending in `[AAD`) until it can be resolved, then flushes. Max holdback is bounded (placeholder max length).
- **Policies:** `redact` (default), `block` (reject with a clear error listing PII types found, never the values), `allow`.
- **Evaluation:** a synthetic dataset (~500 strings, including tricky negatives) with precision/recall per type, generated in CI.

### 4.5 Provider routing and resilience

- **Provider adapters** implement one interface: `chat(request)`, `streamChat(request)`, `embed(texts)`. Adapters: Gemini (OpenAI-compatible endpoint), Groq (OpenAI-compatible), Simulated, and a generic OpenAI-compatible adapter (tested with WireMock; works for OpenAI, Together, Ollama, etc.).
- **Model aliases:** clients call `prahari/fast` or `prahari/smart`; config maps each alias to an ordered chain, for example `fast → [groq:llama, gemini:flash]`.
- **Error classification:** retryable = connect timeout, 429, 500/502/503/504, provider overloaded; non-retryable = 400, 401, 403, 404, content policy. Non-retryable errors are returned immediately, never retried or failed over.
- **Resilience4j:** one circuit breaker per provider (failure-rate and slow-call thresholds), time limits (connect 2 s, first token 15 s, total 60 s), bulkhead per provider to cap concurrency.
- **Simulated provider:** configurable latency distribution, streaming speed, error injection (rate, type), and deterministic responses for tests. Two instances in the demo are labelled honestly: "Primary (simulated)" and "Fallback (simulated)".
- **Fault injection is request-scoped.** The demo "outage" scenario marks only its own requests as faulted (via a server-side scenario context, never a client header on the public gateway), so one visitor's simulated outage never affects another visitor. The scenario uses a dedicated circuit-breaker instance per run.

### 4.6 Rate limiting and budgets

- **Rate limiting:** Bucket4j with a PostgreSQL-backed proxy manager, so limits hold across multiple instances without Redis. Two buckets per key: requests/min and tokens/min.
- **Budgets:** `budget_periods` rows per key and period (day, month). Reservation is a single conditional `UPDATE ... SET reserved = reserved + :est WHERE spent + reserved + :est <= limit`, so there is no race and no explicit lock. Settlement moves the actual cost from `reserved` to `spent`. A scheduled job releases stale reservations (crash safety).
- **Pricing:** a `model_pricing` table (input/output price per 1M tokens, currency, effective date). Costs are shown in INR at a configured rate, labelled "estimated at list price" (free-tier calls cost ₹0 in reality; the dashboard shows list-price savings).

### 4.7 Technology choices

| Layer | Choice | Why (short; full reasoning in ADRs) |
|---|---|---|
| Language | Java 21 (LTS) | Virtual threads; records; pattern matching. |
| Framework | Spring Boot (latest stable 4.x line; fall back to 3.5.x if a key library lags) | Industry standard; strong ecosystem. |
| Concurrency | Spring MVC + virtual threads | Simple blocking code that scales like async; easier to debug than WebFlux. |
| Upstream HTTP | JDK `HttpClient` (via a thin wrapper) | Native streaming of SSE lines, HTTP/2, no extra dependency. |
| Resilience | Resilience4j | Circuit breaker, time limiter, bulkhead. |
| Rate limiting | Bucket4j + PostgreSQL | Distributed limits without Redis (zero cost). |
| DB | PostgreSQL 16 + pgvector (Neon in prod, Docker locally) | One store for relational data and vectors. |
| Migrations | Flyway | Versioned, reviewed schema changes. |
| Embeddings | `EmbeddingProvider` interface: local ONNX model via Spring AI Transformers (all-MiniLM-L6-v2, 384 dims) by default; Gemini embeddings as an option | No quota limits for the public demo; Spring AI used where it fits (off the proxy path). Memory fit on Render verified on day 1. |
| Security | Spring Security, BCrypt, JWT in httpOnly SameSite cookie | Same-origin via Vercel rewrite makes cookies safe and simple. |
| API docs | springdoc-openapi | Swagger UI for the admin API. |
| Observability | Micrometer + Prometheus endpoint, OpenTelemetry tracing, JSON logs (Logback + MDC) | Vendor-neutral; Grafana stack runs locally via Compose profile. |
| Frontend | React 19, TypeScript (strict), Vite, React Router, TanStack Query, Zod, react-hook-form, Tailwind, shadcn/ui, Recharts | Modern, typed, accessible components. |
| Testing | JUnit 5, AssertJ, Mockito, Testcontainers (pgvector image), WireMock, ArchUnit, Vitest + Testing Library, Playwright, k6 | Each layer tested at the right level. |
| CI/CD | GitHub Actions, Dependabot, CodeQL | Free for public repos. |
| Hosting | Vercel (SPA), Render (Docker), Neon (Postgres) | All free tiers. |

---

## 5. Data model

All tables carry `tenant_id` (except global config) and `created_at`/`updated_at`. UUIDv7 primary keys (time-ordered, index-friendly), generated in Java because PostgreSQL 16 has no native UUIDv7 function. A retention job deletes request logs older than a configurable window (7 days in the demo).

| Table | Key columns | Notes |
|---|---|---|
| `tenants` | id, name, slug, status | Demo tenant seeded. |
| `users` | id, tenant_id, email, password_hash, role (`OWNER`, `ADMIN`, `VIEWER`) | Dashboard users. Demo login = `VIEWER`. |
| `api_keys` | id, tenant_id, name, prefix (first 8 chars), key_hash (HMAC-SHA-256 with server pepper), policy_id, status, last_used_at, expires_at | Full key shown once on creation. Lookup by prefix, constant-time hash compare. |
| `policies` | id, tenant_id, pii_mode, pii_types, cache_enabled, semantic_cache_enabled, similarity_threshold, cache_ttl_seconds, allowed_models, rpm_limit, tpm_limit | Attached to keys. |
| `budget_periods` | id, api_key_id, period_type, period_start, limit_inr, spent_inr, reserved_inr | Conditional update for reservations. |
| `model_pricing` | model, provider, input_per_mtok, output_per_mtok, currency, effective_from | Global. |
| `providers` / `model_routes` | alias, ordered provider+model chain, enabled | Config is also overridable by YAML. |
| `cache_entries` | id, tenant_id, scope_hash, exact_hash, embedding vector(384), entity_fingerprint, prompt_redacted, response_redacted (jsonb), model, hit_count, expires_at | HNSW index on `embedding` (cosine); B-tree on `(tenant_id, exact_hash)`. |
| `request_logs` | id, tenant_id, api_key_id, request_id, model_alias, provider, model, status, error_code, cache_outcome, similarity, prompt_tokens, completion_tokens, cost_inr, saved_inr, redaction_counts (jsonb), fallback_chain (jsonb), stage_timings (jsonb), latency_ms, streamed, created_at | Redacted prompt/response stored only if the policy enables it. Monthly partitioning is noted as future work. |
| `audit_events` | id, tenant_id, actor_user_id, action, target_type, target_id, details (jsonb), created_at | Append-only: key created/revoked, policy changed, budget changed, cache purged. |

---

## 6. API design

### 6.1 Gateway API (OpenAI-compatible)
- `POST /v1/chat/completions` — OpenAI shape. Errors use the OpenAI error envelope `{ "error": { "message", "type", "code" } }` so SDKs handle them natively.
- `GET /v1/models`
- Response headers: see FR-15.

### 6.2 Admin API (`/api/v1/...`, JSON, RFC 9457 `application/problem+json` errors, cursor pagination)
- `POST /api/v1/auth/login`, `POST /api/v1/auth/logout`, `POST /api/v1/auth/demo`, `GET /api/v1/auth/me`
- `GET|POST /api/v1/keys`, `POST /api/v1/keys/{id}/rotate`, `DELETE /api/v1/keys/{id}`
- `GET|POST|PUT /api/v1/policies`
- `GET|PUT /api/v1/keys/{id}/budgets`
- `GET /api/v1/requests?cursor=&model=&status=&cache=` and `GET /api/v1/requests/{id}`
- `GET /api/v1/metrics/summary?range=24h`, `GET /api/v1/metrics/timeseries?metric=&range=`
- `GET /api/v1/events/stream` (SSE live feed)
- `DELETE /api/v1/cache?keyId=`
- `GET /api/v1/audit-events`

### 6.3 Demo API (`/api/v1/demo/...`)
- `POST /api/v1/demo/scenarios/{cache|pii|outage}/run` — runs a scripted scenario against the demo tenant and returns a step-by-step trace.
- `POST /api/v1/demo/playground` — playground chat (simulated by default; `real=true` uses the protected quota).
- Protection: per-IP rate limit, global daily cap for real-provider calls, Cloudflare Turnstile on real-provider requests.
- Hygiene: a scheduled job resets demo budgets and purges demo data older than 7 days, so the public demo never drifts into a broken state and the database stays within Neon's free storage.

### 6.4 Operations
- `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/prometheus`, `/actuator/info` (build version, git SHA). Only health is public.

---

## 7. Security and privacy

- **API keys:** `pk_live_` + 32 random bytes (base62). Stored as HMAC-SHA-256 with a server-side pepper; prefix for lookup; constant-time compare; revocation and rotation; never logged.
- **Dashboard auth:** BCrypt passwords; short-lived JWT in an httpOnly, Secure, SameSite=Strict cookie; CSRF token for state-changing requests; login rate limiting; role checks via method security.
- **Tenant isolation:** every repository query is tenant-scoped; ArchUnit test forbids repository access outside the tenant-aware layer; integration tests attempt cross-tenant reads and must fail. (PostgreSQL row-level security is noted as a hardening step.)
- **Input limits:** max body size, max messages, max tokens per request; JSON schema validation.
- **Secrets:** environment variables only; `.env` git-ignored; `.env.example` committed; gitleaks in CI.
- **Privacy by default:** no raw prompts or responses persisted; restore maps live only in request memory; PII values never appear in logs, errors, or metrics labels.
- **Headers:** CSP, HSTS, X-Content-Type-Options, Referrer-Policy (set by Vercel config and Spring Security).
- **Supply chain:** Dependabot, CodeQL, pinned GitHub Action versions, Docker image built from a slim JRE base running as non-root.

---

## 8. Observability

- **Logs:** JSON, one line per event, `request_id`, `tenant_id`, `key_prefix` in MDC. No PII.
- **Metrics (Micrometer):** `prahari_requests_total{model,provider,status,cache}`, `prahari_stage_duration_seconds{stage}`, `prahari_tokens_total{direction}`, `prahari_cost_inr_total`, `prahari_saved_inr_total`, `prahari_redactions_total{type}`, `prahari_circuit_state{provider}`, `prahari_fallbacks_total{from,to,reason}`.
- **Tracing:** an OpenTelemetry span per pipeline stage; exported to a local Jaeger/Tempo via the Compose `observability` profile.
- **Dashboard:** the React app shows the business view; a Grafana dashboard JSON is committed for the ops view.
- **Request detail page:** a waterfall of stage timings for a single request (auth → rate limit → PII → cache → provider → restore), which is the most useful screen in a walkthrough.

---

## 9. Frontend

### Pages
1. **Landing** (`/`): the problem story, the one-line integration snippet, three live counters, and buttons into the demo.
2. **Live demo** (`/demo`): three guided scenarios, each showing a step-by-step trace:
   - *Cache:* ask a question twice; then ask a near-duplicate with a different amount and show the entity guard refusing the hit.
   - *PII:* send a message with an Aadhaar number; side-by-side "what the provider saw" vs "what the user saw".
   - *Outage:* fail the primary simulated provider; watch the circuit open and the fallback answer.
3. **Overview** (`/app`): spend, savings, cache hit rate, p95 latency, redactions, errors; time-series charts; live request feed (SSE).
4. **Requests** (`/app/requests`): filterable table; detail page with stage waterfall, headers, redaction summary, fallback chain.
5. **API keys** (`/app/keys`): create (show once + copy), rotate, revoke, attach policy.
6. **Policies** (`/app/policies`): PII mode and types, cache settings, model allowlist, rate limits.
7. **Budgets** (`/app/budgets`): limits and usage bars per key.
8. **Playground** (`/app/playground`): chat with model alias selector, toggles for cache/PII, and a "with Prahari vs direct" comparison.
9. **Docs** (`/docs`): quickstart for Python, Node, Java, and curl.

### Standards
- TypeScript strict; Zod schemas validate every API response; generated types from the OpenAPI spec.
- TanStack Query for server state; no global client state library.
- Accessible components (shadcn/Radix), keyboard navigation, dark/light theme.
- Loading, empty, and error states on every page; a "backend waking up" state for cold starts.
- ESLint + Prettier; Vitest for components and hooks; Playwright for the demo flows.

---

## 10. Repository structure

```
prahari-ai/
├── backend/                     # Spring Boot (Maven wrapper)
│   └── src/main/java/ai/prahari/
│       ├── gateway/             # /v1 controllers, pipeline, stages, SSE writer
│       ├── provider/            # adapters, routing, resilience, simulated provider
│       ├── cache/               # exact + semantic cache, entity guard
│       ├── pii/                 # detectors, redactor, streaming restorer
│       ├── embedding/           # EmbeddingProvider (local ONNX, Gemini)
│       ├── ratelimit/           # Bucket4j integration
│       ├── budget/              # reservations, settlement, pricing
│       ├── tenancy/             # tenants, keys, policies, auth for keys
│       ├── admin/               # admin REST API, auth, audit
│       ├── demo/                # scenarios, playground, abuse protection
│       ├── observability/       # metrics, logging, tracing config
│       └── common/              # errors, ids, time, config
├── frontend/                    # React + Vite
├── evals/                       # datasets + eval runners (cache safety, PII)
├── loadtest/                    # k6 scripts + results
├── deploy/                      # docker-compose.yml, Grafana dashboard, render.yaml
├── docs/
│   ├── PLAN.md                  # this document
│   ├── ARCHITECTURE.md          # diagrams + pipeline walkthrough
│   └── adr/                     # Architecture Decision Records
├── .github/workflows/           # ci.yml, keepalive.yml, codeql.yml
└── README.md
```

Package-by-feature with ArchUnit rules: features talk to each other through interfaces, controllers never touch repositories directly.

---

## 11. Testing strategy

| Level | Tools | What it covers |
|---|---|---|
| Unit | JUnit 5, AssertJ, Mockito | Detectors and checksums, entity fingerprint, streaming restorer edge cases, cost calculation, error classification, budget math. Property-based tests (jqwik) for the restorer and checksums. |
| Integration | Spring Boot Test, Testcontainers (`pgvector/pgvector:pg16`) | Repositories, Flyway migrations, budget race (100 concurrent reservations), semantic cache queries, tenant isolation. |
| Contract | WireMock | Provider adapters: success, 429 with `Retry-After`, 5xx, timeouts, malformed and partial SSE streams. |
| Architecture | ArchUnit | Layering and tenant-access rules. |
| API | MockMvc / REST Assured | Gateway compatibility, verified with the official OpenAI Python and Node SDKs in a CI job. |
| Frontend | Vitest, Testing Library | Components, hooks, schema parsing. |
| End to end | Playwright | Demo scenarios and key management against the Compose stack. |
| Evals | Java eval runner over `evals/` datasets | Cache false-hit rate; PII precision/recall. Reports as Markdown artifacts in CI. |
| Load | k6 | Throughput, p50/p95/p99 overhead, cache-hit latency; results committed to `loadtest/results/`. |

Coverage gate: JaCoCo ≥ 80% lines on `gateway`, `pii`, `cache`, `budget`, `ratelimit`, `provider`.

---

## 12. CI/CD and environments

| Environment | How it runs |
|---|---|
| Local | `docker compose up` (Postgres + pgvector, backend, frontend); optional `--profile observability` adds Prometheus, Grafana, Jaeger. |
| CI | GitHub Actions on every push/PR. |
| Production demo | Vercel (frontend) + Render (backend Docker image) + Neon (Postgres). |

**`ci.yml` jobs:** backend build + unit + integration tests + JaCoCo gate → frontend lint + typecheck + tests + build → SDK compatibility tests → evals → Docker image build → gitleaks. **`codeql.yml`** weekly and on PR. **`keepalive.yml`** pings `/actuator/health` every 10 minutes (only if Render's terms allow; otherwise disabled and the UI shows a wake-up state).

Deploy: merge to `main` → Render auto-deploys the Docker image (Flyway migrates on startup) → Vercel deploys the frontend. Conventional Commits; small PR-sized commits; `CHANGELOG.md` generated from commits.

---

## 13. Build plan (2 × 12-hour days)

Priorities: P0 must ship, P1 should ship, P2 only if ahead of schedule. If behind, cut from the bottom of the current day.

### Day 1: backend

| Hours | Deliverable | Definition of done |
|---|---|---|
| 0–1 | Monorepo scaffold, Maven wrapper, Vite app, Compose with pgvector, Flyway baseline, CI skeleton | `docker compose up` works; CI green. (P0) |
| 1–3 | Gateway core: OpenAI DTOs, pipeline framework, simulated provider, streaming SSE pass-through | OpenAI Python SDK works against it, stream and non-stream. (P0) |
| 3–4.5 | Tenancy + API keys + policies; admin auth | Keys created, hashed, enforced; tests pass. (P0) |
| 4.5–5.5 | Rate limiting (Bucket4j/Postgres) + budgets (reserve/settle) | Concurrency test: no overspend under 100 parallel requests. (P0) |
| 5.5–7.5 | PII detectors + redactor + streaming restorer | Unit + property tests pass; PII eval ≥ 0.95 precision. (P0) |
| 7.5–9.5 | Exact cache + embeddings + semantic cache + entity guard | Cache eval runs; guard eliminates the labelled false hits. (P0) |
| 9.5–11 | Gemini + Groq adapters, routing, Resilience4j, fallback, WireMock tests | Failover demo works; non-retryable errors not retried. (P0) |
| 11–12 | Request logging (async batch), metrics, admin API for logs/metrics, SSE event stream | Every request visible via API with stage timings. (P0) |

### Day 2: frontend, quality, ship

| Hours | Deliverable | Definition of done |
|---|---|---|
| 0–1 | Frontend foundation: routing, layout, auth, API client with Zod, theme | Login + demo login work. (P0) |
| 1–4 | Overview, Requests + detail waterfall, Keys, Policies, Budgets | All admin flows usable end to end. (P0) |
| 4–6 | Landing + Live demo (3 scenarios) + Playground | A stranger understands the product in 60 seconds. (P0) |
| 6–8 | Playwright e2e, SDK compatibility job, eval reports in CI, k6 run, coverage gate | CI green with all gates. (P0) |
| 8–10 | Deploy: Neon, Render, Vercel rewrites, env config, Turnstile, keep-alive | Vercel link works end to end from a fresh browser. (P0) |
| 10–12 | README (GIF, numbers, quickstart), ARCHITECTURE.md, ADRs, demo video, resume bullets | Repo ready to share. (P0) |
| stretch | Grafana dashboard JSON, OpenTelemetry traces, Postgres RLS, prompt-injection heuristics | (P2) |

---

## 14. Architecture Decision Records to write

1. Spring MVC with virtual threads instead of WebFlux.
2. Own thin provider adapters instead of a framework abstraction on the proxy path.
3. Redact before cache; cache stores only redacted content.
4. Entity-guarded semantic cache and how the threshold was chosen (with eval data).
5. Reserve-then-settle budgets with a conditional update instead of locks.
6. Bucket4j on PostgreSQL instead of Redis (zero cost, fewer moving parts) and when to switch.
7. Fallback only before the first streamed byte.
8. Local ONNX embeddings as default; Gemini as an option.
9. HMAC-hashed API keys with prefix lookup.
10. Single-origin deployment via Vercel rewrites; cookie-based dashboard auth.
11. Simulated provider for demo and load testing; honest labelling.

---

## 15. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Free LLM quotas are very small and change often | Simulated provider by default; real calls behind a global daily cap, per-IP limit and Turnstile; Prahari's own budgets protect the quota. |
| Render free instance has 512 MB RAM | Tune JVM (`-XX:MaxRAMPercentage`, Serial/G1 settings), measure on day 1; if the ONNX model does not fit, switch the demo to Gemini embeddings with caching of embeddings. |
| Render cold starts (~1 min) | Keep-alive cron if allowed; explicit "waking up" UI; README video. |
| Neon compute hours (100 CU-h/month) and scale-to-zero | Small pool size, short idle timeout; demo traffic is light. |
| Several DB round trips per request inflate gateway overhead | Cache API-key and policy lookups in memory (Caffeine, short TTL, evicted on change); deploy Render and Neon in the same region; latency targets are measured locally and production numbers are reported separately. |
| Vercel external rewrites may buffer or time out long SSE streams | Verify on deploy day; if streaming through the rewrite fails, the browser opens SSE directly to the Render origin with a strict CORS allowlist. |
| Embedding model download at startup (cold start, network dependency) | Bake the ONNX model into the Docker image at build time. |
| LLM rewrites PII placeholders | System hint to preserve placeholders; eval measures restore success; unrestored placeholders are reported in the log. |
| Two-day timeline slips | Strict P0/P1/P2 order; cut stretch items first; never cut tests on core modules. |
| "Isn't this just LiteLLM?" from reviewers | Differentiators are explicit and measured: entity-guarded cache with eval, Indian PII with checksums and streaming restore, reserve/settle budgets, documented ADRs. |
| Library compatibility with the newest Spring Boot line | Verify on scaffold; fall back to the latest 3.5.x if needed (ADR records the choice). |

---

## 16. Success metrics (what goes on the resume)

Measured, not estimated:
- Gateway overhead p95 (ms) and throughput (req/s) from k6.
- Cache hit latency vs provider latency; cost saved on a replayed realistic workload (%).
- Semantic cache false-hit rate with vs without the entity guard.
- PII precision/recall per type.
- Test count and coverage.

Draft bullet (numbers filled in after measurement):
> Built **Prahari AI**, an OpenAI-compatible LLM gateway (Java 21, Spring Boot, PostgreSQL/pgvector, React): entity-guarded semantic cache cut repeat-query cost by X% with Y% false hits (vs Z% unguarded), Indian-PII redaction with checksum validation and streaming-safe restore, reserve/settle budgets and circuit-breaker failover; N req/s at p95 M ms gateway overhead.

---

## 17. Open items to verify at the start of the build

- Current Gemini and Groq free-tier limits in each console (user).
- Gemini OpenAI-compatible endpoint support for `stream_options.include_usage`; if absent, count streamed tokens locally.
- Spring Boot 4.x compatibility of springdoc, Bucket4j, Resilience4j, and Spring AI Transformers.
- Render terms on keep-alive pings; Render memory fit for the ONNX embedding model.
- Cloudflare Turnstile free tier for the demo.
- Vercel external rewrites with SSE streaming (see risks).
- Matching free regions for Render and Neon.

---

## 18. Review log

**Review 1 (2026-12-10), changes made:**
- Budget exhaustion returns `429 insufficient_quota` (OpenAI-native) instead of a `402`-style error.
- Entity guard now includes likely proper nouns; names are the most common false-hit case after amounts.
- Semantic threshold is chosen from eval data for the chosen embedding model, not hard-coded.
- Streaming responses are written to the cache only after successful completion.
- Demo fault injection is request-scoped so concurrent visitors do not affect each other.
- Added demo hygiene (budget reset, 7-day retention) and UUIDv7 generation in Java.
- Added risks: DB round trips (in-memory key/policy cache, co-located regions), SSE through Vercel rewrites, embedding model download.
- License: MIT.
