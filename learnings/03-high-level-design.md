# 03 · High-level design (HLD)

> This file explains Prahari's architecture: the parts, how they talk, the order of work inside
> a request, the data it keeps, where it runs, and why it was built this way. It assumes you
> have read [01-functional-overview.md](01-functional-overview.md) and know the concepts in
> [02-prerequisites.md](02-prerequisites.md). Class-level detail is in
> [04-low-level-design.md](04-low-level-design.md).
>
> Backend paths are shortened: `…/prahari/` = `backend/src/main/java/ai/prahari/`.

---

## 1. Goals and non-goals

### Goals

1. **Drop-in OpenAI compatibility.** `POST /v1/chat/completions` (streaming and non-streaming)
   and `GET /v1/models`, so any OpenAI SDK works by changing the base URL.
2. **Cost control.** Exact cache, a *safe* semantic cache, per-key INR budgets, per-key rate
   limits, and a cost and savings figure for every request.
3. **Privacy.** Indian PII detection with checksums, reversible masking (including in streams
   and tool-call arguments), and no raw PII stored anywhere.
4. **Reliability.** Ordered provider chains with fallback on retryable errors, a circuit
   breaker per provider, and bounded timeouts.
5. **Observability.** A log row, metrics and a live event for every request, with per-stage
   timings.
6. **Zero-cost hosting.** Runs on free tiers: Vercel, Render (512 MB), Neon.
7. **Measured quality.** Evals for cache safety and PII accuracy, and a load test, with the
   numbers committed to the repository.

### Non-goals (v1)

Prompt-injection detection, MCP server, SSO, Kubernetes, billing, multimodal requests, caching
of tool-call responses, OpenTelemetry tracing, PostgreSQL row-level security (README "Roadmap
and non-goals"). Names and addresses were also out of scope for v1; addresses came later
(ADR-0013), and names as an opt-in model (ADR-0015).

### Key takeaways

- The product promise is "change one line, get cost, privacy and reliability".
- Free-tier hosting is a hard constraint, and it drives several decisions below.

---

## 2. Requirements

### Functional requirements

| ID | Requirement | Where it is implemented |
|---|---|---|
| FR-1 | OpenAI chat completions, streaming (SSE) and non-streaming | `gateway/web/ChatCompletionsController`, `gateway/GatewayService` |
| FR-2 | List models the key may use | `ChatCompletionsController.models` |
| FR-3 | Authenticate by API key; each key has a tenant and a policy | `tenancy/ApiKeyService` |
| FR-4 | Per-key token-bucket limits (requests/min, tokens/min), `429` + `Retry-After` | `ratelimit/RateLimiter` |
| FR-5 | Per-key daily/monthly INR budgets, `429 insufficient_quota` | `budget/BudgetService` |
| FR-6 | Detect Aadhaar, PAN/GSTIN, card, UPI, IFSC, phone, email, labelled bank account numbers, postal addresses with a PIN code, a policy's own deny-list terms and, opt-in, passwords and keys and person names (local NER model); policy `REDACT` / `BLOCK` / `ALLOW` | `pii/*` |
| FR-7 | Restore masked values in responses, including streams | `pii/RedactionSession`, `pii/StreamingRestorer` |
| FR-8 | Exact cache | `cache/CacheKeys`, `cache/ResponseCache` |
| FR-9 | Semantic cache with an entity guard | `cache/EntityFingerprint`, `cache/ContentGuard` |
| FR-10 | Alias → ordered provider chain; fallback before the first streamed byte | `provider/RoutingService` |
| FR-11 | Circuit breaker per provider | `RoutingService` (Resilience4j) |
| FR-12 | Log every request (redacted) with stage timings | `observability/RequestLogWriter` |
| FR-13 | Admin API + dashboard: keys, policies, budgets, requests, metrics, live feed, audit | `admin/*`, `frontend/` |
| FR-14 | Public demo: read-only login, scripted scenarios, playground | `demo/*`, `AuthController.demo` |
| FR-15 | `x-prahari-*` response headers explain every decision | `GatewayService.headers` |
| FR-16 | Per-request headers that can only tighten the policy | `ClientOptions`, `GatewayService.stricter` |
| FR-17 | Output guard: per-policy banned phrases in answers, masked or the answer replaced (ADR-0016) | `guard/OutputGuard`, `guard/StreamingOutputGuard` |

(IDs follow `docs/PLAN.md` §3.1.)

### Non-functional requirements

| Quality | Target in `docs/PLAN.md` | What the code does / what was measured |
|---|---|---|
| Latency (cache hit) | p95 ≤ 50 ms | Measured p95 33 ms under 20 virtual users on a laptop |
| Latency (overhead on a miss) | p95 ≤ 15 ms without embedding, ≤ 40 ms with semantic lookup | Measured p95 207 ms, p50 61 ms under 40 users on one laptop, where embedding on the CPU competes with load; see §12 |
| Throughput | ≥ 300 req/s on a laptop | Measured 218 req/s average across the scenarios, 0 errors |
| Cost | ₹0 to build, run and demo | Free tiers; simulated providers by default; real calls capped per day in the demo |
| Privacy | Cache and logs hold only redacted text | Enforced in `GatewayService.lookupCache` (bypass when raw PII could be stored) and `finish` (content only when `store_content`) |
| Availability | Survive one provider failing | Fallback chain plus circuit breakers |
| Memory | Fit 512 MB | Heap capped at 45% of RAM; ONNX Runtime loads the model from its file, off the heap (no Spring AI, PR #25). Start-up peaked at about 335 MB in a 512 MB container (ADR-0008); with Ask Prahari, a first start on an empty database peaks at 366 to 392 MB (ADR-0014, ADR-0015). The comments in `backend/Dockerfile` explain each flag |
| Security | Hashed keys, secrets only from the environment | `ApiKeyService` (HMAC), `SecretsCheck` |
| Operability | Probes, structured logs, metrics, graceful shutdown | `application.yml` probes, `LOG_FORMAT`, Micrometer, `server.shutdown: graceful` |

Measured values come from `README.md` "Measured results", `loadtest/results/local-2026-12-10.md`
and `evals/results/`. Note that the load test ran on 2026-12-10, before the backend hardening
merged in PR #15.

### Key takeaways

- Every functional requirement maps to one package.
- Some performance targets in the plan were not met on a laptop; the docs report the measured numbers honestly.

---

## 3. System context

Who and what is outside Prahari, and how they connect.

```mermaid
flowchart LR
  subgraph People
    EC["End customer"]
    PT["Platform team / admin"]
    VIS["Demo visitor"]
  end
  subgraph Apps
    APP["Customer app<br/>(OpenAI SDK, server side)"]
    PAY["PaySetu chatbot<br/>(example app)"]
  end
  PRA["Prahari<br/>gateway + dashboard"]
  subgraph Providers["LLM providers"]
    GEM["Google Gemini<br/>(OpenAI-compatible endpoint)"]
    GRQ["Groq"]
  end
  EC --> APP
  EC --> PAY
  APP -- "HTTPS /v1 with pk_live key" --> PRA
  PAY -- "HTTPS /v1 with pk_live key" --> PRA
  PT -- "browser, session cookie" --> PRA
  VIS -- "browser, demo viewer session" --> PRA
  PRA -- "redacted requests" --> GEM
  PRA -- "redacted requests" --> GRQ
```

Gemini and Groq are optional. With no keys configured, every alias falls back to the in-process
simulated providers, which are part of Prahari itself.

---

## 4. Containers and components

```mermaid
flowchart TB
  subgraph Browser
    SPA["Dashboard SPA<br/>React 19 + Vite + TanStack Query"]
    CHATUI["PaySetu chat UI<br/>React"]
  end
  subgraph PaySetuServer["PaySetu server"]
    FN["/api/chat function<br/>server/chat.ts + openai SDK"]
  end
  subgraph Gateway["Prahari gateway (one Spring Boot process)"]
    direction TB
    CTRL["ChatCompletionsController<br/>/v1/*"]
    PIPE["GatewayService<br/>the pipeline"]
    AUTHK["ApiKeyService"]
    RL["RateLimiter"]
    PII["PII: PiiDetector,<br/>RedactionSession"]
    CACHE["ResponseCache +<br/>EntityFingerprint + ContentGuard"]
    EMB["ONNX MiniLM embedder<br/>(platform-thread pool)"]
    BUD["BudgetService +<br/>PricingService"]
    ROUTE["RoutingService<br/>circuit breakers"]
    SIM["SimulatedProvider x2"]
    OAI["OpenAiCompatibleProvider"]
    LOGW["RequestLogWriter<br/>(async batches)"]
    LIVE["LiveEvents<br/>(SSE fan-out)"]
    ADMIN["Admin API /api/v1/*<br/>auth, keys, policies, requests"]
    DEMO["Demo API /api/v1/demo/*"]
  end
  DB[("PostgreSQL 16 + pgvector")]
  EXT["Gemini / Groq"]

  SPA -- "/api/v1 + cookie + CSRF" --> ADMIN
  SPA -- "/api/v1/events/stream (SSE)" --> LIVE
  SPA -- "/api/v1/demo" --> DEMO
  CHATUI --> FN
  FN -- "/v1/chat/completions" --> CTRL
  CTRL --> AUTHK
  CTRL --> PIPE
  DEMO --> PIPE
  PIPE --> RL
  PIPE --> PII
  PIPE --> CACHE
  CACHE --> EMB
  PIPE --> BUD
  PIPE --> ROUTE
  ROUTE --> SIM
  ROUTE --> OAI
  OAI --> EXT
  PIPE --> LOGW
  PIPE --> LIVE
  AUTHK --> DB
  RL --> DB
  CACHE --> DB
  BUD --> DB
  LOGW --> DB
  ADMIN --> DB
```

| Component | Responsibility | Talks to |
|---|---|---|
| Dashboard SPA (`frontend/`) | Landing page, public demo, user guide, docs, sign-in, admin dashboard | Admin, demo and live-events APIs (same origin) |
| PaySetu (`examples/paysetu-support/`) | Example customer app | Prahari `/v1` through the OpenAI SDK |
| `ChatCompletionsController` | HTTP edge: request ID, auth before body, size limit, JSON parse, headers | `ApiKeyService`, `GatewayService` |
| `GatewayService` | The ordered pipeline | Every core service |
| `RateLimiter` | Token buckets in Postgres | DB |
| PII package | Detect, mask, restore | Pure Java, no Spring |
| Guard package | Output guard: masks banned phrases in answers, or replaces the answer | Pure Java |
| Cache package | Keys, exact + semantic lookup, guards, storage | Embedder, DB |
| Embedder | MiniLM on ONNX Runtime, in process | None (local files) |
| Budget package | Reserve/settle/release holds, list-price costs | DB |
| Provider package | Adapters, alias chains, fallback, circuit breakers | Gemini, Groq, simulated |
| Observability | Async request logs, live SSE events, maintenance jobs | DB, browsers |
| Admin package | Login, sessions, keys, policies, request explorer, metrics, audit | DB |
| Demo package | Scripted scenarios and playground against the demo tenant | `GatewayService` |
| Ask package | Docs assistant: hybrid search over the bundled docs and cited answers through the gateway | Embedder, `GatewayService`, DB (stored vectors) |

There is **one deployable backend, one database, one static frontend**. No Redis, no message
queue, no separate vector database (`docs/ARCHITECTURE.md` §1).

### Key takeaways

- The gateway is a modular monolith: clear packages, one process.
- PostgreSQL holds relational data, vectors, rate-limit buckets and logs.

---

## 5. The request pipeline

Every `/v1/chat/completions` request runs the same stages in this order
(`GatewayService.handle`). Each stage is timed with `ctx.time("<stage>", ...)`; the timings go
into the request log and the dashboard's waterfall.

```mermaid
flowchart TD
  A["1. auth<br/>verify API key (in the controller, before the body is read)"] --> B["2. validate<br/>model alias allowed, messages, n = 1"]
  B --> C["3. rate_limit<br/>rpm bucket, then tpm bucket"]
  C --> D["4. pii<br/>redact every message and tool-call argument"]
  D --> BL{"BLOCK mode and<br/>PII found?"}
  BL -- "yes" --> E403["403 pii_blocked"]
  BL -- "no" --> E["5. cache<br/>exact, then semantic + guards"]
  E --> H{"hit?"}
  H -- "exact or semantic" --> OG["10. output_guard<br/>banned phrases: mask or replace"]
  H -- "miss, guard_blocked, bypass" --> F["6. budget<br/>reserve estimated cost"]
  F --> G["7. provider<br/>route + fallback + circuit breakers"]
  G --> S["8. budget settle<br/>actual cost"]
  S --> CS["9. cache_store<br/>redacted answer only"]
  CS --> OG
  OG --> R["11. restore PII<br/>into the answer"]
  R --> OUT["Response + x-prahari headers"]
  OUT -.-> LOG["12. finish<br/>metrics (sync), request log + live event (async)"]
```

Why this order (from the class comment and ADRs):

| Rule | Reason |
|---|---|
| Auth before reading the body | Unauthenticated callers cost no memory and learn nothing |
| Rate limit before PII and cache | Abuse is rejected before any expensive work |
| PII before cache | The cache never sees raw PII (ADR-0003) |
| Cache before budget | A hit costs nothing, so it never touches the budget |
| Budget before provider | Only calls that will spend money take a hold |
| Settle before cache store | Usage is known only after the call |
| Store the *redacted* answer, then restore | The stored copy has placeholders; each caller gets their own values |
| Output guard after cache store, before restore | The cache keeps the provider's text, because keys with different policies share entries. The guard never sees the caller's restored values (ADR-0016) |
| Log asynchronously | Logging never slows the response |

On any error after the budget hold, the hold is released (`safeRelease`). If a streamed
response is already committed, the error is sent inside the stream instead of as a JSON error.

### Key takeaways

- The order is a design decision, not an accident; each step protects the next.
- Cache hits skip budget, provider and settle entirely.

---

## 6. Sequence diagrams

### 6.1 Cache miss (non-streaming)

```mermaid
sequenceDiagram
  autonumber
  participant App
  participant C as ChatCompletionsController
  participant K as ApiKeyService
  participant G as GatewayService
  participant RL as RateLimiter
  participant P as RedactionSession
  participant RC as ResponseCache
  participant B as BudgetService
  participant R as RoutingService
  participant LLM as Provider
  participant DB as Postgres
  App->>C: POST /v1/chat/completions (Bearer key)
  C->>K: authenticate(key)
  K->>DB: find key by prefix (unless cached 15 s)
  C->>C: read body (max 1 MiB) and parse JSON
  C->>G: handle(ctx, principal, body)
  G->>G: validate
  G->>RL: tryAcquire rpm, then tpm
  RL->>DB: atomic upsert on rate_limit_buckets
  G->>P: redact(messages)
  G->>RC: lookup(scope, exact hash)
  RC->>DB: exact match by tenant and exact_hash
  RC->>RC: embed final user message
  RC->>DB: 5 nearest in same scope and embedding model
  RC-->>G: MISS (best similarity below threshold)
  G->>B: reserve(estimated cost)
  B->>DB: conditional UPDATE per period
  G->>R: chat(alias, redacted body)
  R->>LLM: POST /chat/completions
  LLM-->>R: 200 + usage
  R-->>G: response, provider, model
  G->>B: settle(actual cost)
  G->>RC: store(redacted answer, embedding)
  RC->>DB: INSERT ON CONFLICT (tenant, exact_hash)
  G->>P: restore(answer)
  G-->>C: body + x-prahari headers
  C-->>App: 200 JSON
  G--)DB: request log (async batch)
```

### 6.2 Semantic hit

```mermaid
sequenceDiagram
  autonumber
  participant App
  participant G as GatewayService
  participant RC as ResponseCache
  participant E as Embedder
  participant DB as Postgres
  participant FP as EntityFingerprint
  participant CG as ContentGuard
  App->>G: "how do I reset my password" (after auth, validate, rate limit, redact)
  G->>RC: lookup
  RC->>DB: exact match?
  DB-->>RC: none
  RC->>E: embed(prompt)
  E-->>RC: 384-dim unit vector
  RC->>DB: nearest 5 in scope (cosine)
  DB-->>RC: candidates, best first
  RC->>FP: fingerprint(new prompt) equals candidate fingerprint?
  FP-->>RC: equal
  RC->>CG: conflicts(new, cached prompt, cached answer)?
  CG-->>RC: no conflict
  RC->>DB: hit_count + 1
  RC-->>G: SEMANTIC + cached answer
  G->>G: restore PII with this request's map
  G-->>App: 200, x-prahari-cache semantic, provider cache, cost 0
```

### 6.3 Guard block (₹500 vs ₹5000)

```mermaid
sequenceDiagram
  autonumber
  participant App
  participant G as GatewayService
  participant RC as ResponseCache
  participant DB as Postgres
  participant B as BudgetService
  participant R as RoutingService
  App->>G: "Please transfer ₹5000 to Ravi today"
  G->>RC: lookup
  RC->>DB: nearest in scope
  DB-->>RC: "Please transfer ₹500 to Ravi today" (very high similarity)
  RC->>RC: fingerprints differ (num 5000 vs num 500)
  RC-->>G: GUARD_BLOCKED (similarity of refused candidate)
  G->>B: reserve
  G->>R: chat
  R-->>G: fresh answer
  G->>B: settle
  G->>RC: store new entry (its own exact hash)
  G-->>App: 200, x-prahari-cache guard_blocked
```

### 6.4 Failover with a circuit breaker

```mermaid
sequenceDiagram
  autonumber
  participant G as GatewayService
  participant R as RoutingService
  participant CB1 as Breaker primary
  participant P1 as Primary provider
  participant CB2 as Breaker fallback
  participant P2 as Fallback provider
  G->>R: chat(alias)
  R->>CB1: tryAcquirePermission
  alt circuit closed
    CB1-->>R: allowed
    R->>P1: call
    P1-->>R: 503 (retryable)
    R->>CB1: onError
    Note over R: attempt 1 recorded as failed
  else circuit open
    CB1-->>R: denied
    Note over R: attempt 1 recorded as skipped, no network call
  end
  R->>CB2: tryAcquirePermission
  CB2-->>R: allowed
  R->>P2: call
  P2-->>R: 200
  R->>CB2: onSuccess
  R-->>G: answer from fallback
  Note over G: header x-prahari-fallbacks 1
```

A non-retryable error (such as a `400` content refusal) does **not** follow this path: the
router records the attempt as `rejected`, tells the breaker it was a success (the provider is
healthy), and returns the error to the caller at once.

### 6.5 Streaming

```mermaid
sequenceDiagram
  autonumber
  participant App
  participant G as GatewayService
  participant R as RoutingService
  participant LLM as Provider
  participant SR as StreamingRestorer
  participant S as ServletStreamSink
  App->>G: stream true (after auth ... budget reserve)
  G->>R: stream(alias)
  R->>LLM: POST with stream true and include_usage
  LLM-->>R: 200 headers
  R->>LLM: pull first chunk
  alt first chunk fails
    R->>R: mark retryable, try next provider
  end
  R-->>G: primed stream + first chunk
  G->>S: begin(headers) - response committed
  loop each chunk
    G->>SR: push(delta content)
    SR-->>G: text safe to emit, placeholders restored
    G->>S: write one SSE data line
  end
  G->>SR: flush on finish_reason
  G->>S: write [DONE]
  G->>G: settle budget, store in cache if finish_reason stop
  opt provider fails mid-stream
    G->>S: in-band error event, then [DONE]
  end
```

### 6.6 Dashboard login and live events

```mermaid
sequenceDiagram
  autonumber
  participant B as Browser SPA
  participant V as Vercel rewrite
  participant A as AuthController
  participant F as SessionCookieFilter
  participant L as LiveEvents
  participant G as GatewayService
  B->>V: GET /api/v1/auth/csrf
  V->>A: forward
  A-->>B: Set-Cookie XSRF-TOKEN
  B->>A: POST /api/v1/auth/login + X-XSRF-TOKEN (or POST /auth/demo)
  A->>A: rate limits, BCrypt check
  A-->>B: Set-Cookie prahari_session (JWT, HttpOnly, SameSite Strict)
  B->>F: GET /api/v1/events/stream (cookie)
  F->>F: verify JWT, check token_version and tenant in DB
  F->>L: subscribe(tenant)
  L-->>B: event ready
  Note over G,L: later, any request of this tenant finishes
  G->>L: publish(tenant, entry) - never blocks
  L-->>B: event request (content-free summary)
  L-->>B: comment keep-alive every 25 s when idle
```

### Key takeaways

- Every flow shares the same front half (auth → redact) and differs at the cache.
- Streaming primes one chunk before committing, which is what makes stream fallback possible.

---

## 7. Data model overview

Thirteen tables, created by eight Flyway migrations (`backend/src/main/resources/db/migration/`).
All primary keys are UUIDv7 values generated in Java, except those of `rate_limit_buckets`,
`budget_limits`, `model_pricing` and `doc_embeddings`.

```mermaid
erDiagram
  tenants ||--o{ users : "has"
  tenants ||--o{ policies : "owns"
  tenants ||--o{ api_keys : "owns"
  policies ||--o{ api_keys : "applies to"
  api_keys ||--o| budget_limits : "limited by"
  api_keys ||--o{ budget_periods : "spends in"
  api_keys ||--o{ budget_reservations : "holds"
  tenants ||--o{ cache_entries : "scopes"
  api_keys |o--o{ cache_entries : "stored by"
  tenants ||--o{ request_logs : "logs"
  tenants ||--o{ audit_events : "audits"

  tenants {
    uuid id PK
    text slug UK
    text status "ACTIVE or SUSPENDED"
  }
  users {
    uuid id PK
    uuid tenant_id FK
    text email UK
    text password_hash "BCrypt"
    text role "OWNER ADMIN VIEWER"
    int token_version "V4"
  }
  policies {
    uuid id PK
    uuid tenant_id FK
    text pii_mode
    textarray pii_types
    textarray pii_custom_terms "V6, deny-list"
    textarray output_banned_terms "V8"
    text output_action "V8, MASK or REPLACE"
    text output_replacement "V8"
    bool cache_enabled
    bool semantic_cache_enabled
    float similarity_threshold
    int cache_ttl_seconds
    int rpm_limit
    int tpm_limit
    bool store_content
  }
  api_keys {
    uuid id PK
    uuid policy_id FK
    text prefix UK
    text key_hash "HMAC-SHA-256"
    text status "ACTIVE or REVOKED"
  }
  budget_limits {
    uuid api_key_id PK
    numeric daily_limit_inr
    numeric monthly_limit_inr
  }
  budget_periods {
    uuid id PK
    uuid api_key_id FK
    text period_type "DAY or MONTH"
    date period_start
    numeric limit_inr
    numeric spent_inr
    numeric reserved_inr
  }
  budget_reservations {
    uuid id PK
    uuid api_key_id FK
    uuidarray period_ids
    numeric amount_inr
  }
  cache_entries {
    uuid id PK
    uuid tenant_id FK
    text scope_hash
    text exact_hash "unique per tenant, V5"
    vector embedding "384 dims, HNSW"
    text embedding_model "V5"
    text entity_fingerprint
    text prompt_redacted
    jsonb response_redacted
    timestamptz expires_at
  }
  request_logs {
    uuid id PK
    uuid tenant_id FK
    text request_id
    text cache_outcome
    numeric cost_inr
    numeric saved_inr
    jsonb redaction_counts
    jsonb fallback_chain
    jsonb stage_timings
    text output_guard_action "V8"
    int output_guard_hits "V8"
  }
  audit_events {
    uuid id PK
    uuid tenant_id FK
    text action
    jsonb details
  }
  model_pricing {
    text provider PK
    text model PK
    date effective_from PK
    numeric input_per_mtok
    numeric output_per_mtok
  }
  rate_limit_buckets {
    text bucket_key PK
    float tokens
    timestamptz updated_at
  }
  doc_embeddings {
    text model PK
    text text_hash PK
    vector embedding "384 dims, V7"
  }
```

What is deliberately **not** stored: raw PII values, the placeholder map, API key plaintext,
and (unless `store_content` is on) prompt and response text.

### Key takeaways

- Every business row carries `tenant_id`; every admin query filters by it.
- The cache table stores redacted text plus the vector, fingerprint and scope it needs for safe matching.

---

## 8. Deployment

Step-by-step instructions live in [`docs/DEPLOYMENT.md`](../docs/DEPLOYMENT.md); this section explains the shape.
The system has been live since Dec 2026: dashboard `https://prahari-ai-sigma.vercel.app`, PaySetu
`https://paysetu-support.vercel.app`, backend `https://prahari-ai-csfx.onrender.com`.

```mermaid
flowchart LR
  subgraph Users
    BR["Browser"]
    SDK["Server-side app<br/>(OpenAI SDK)"]
  end
  subgraph VercelA["Vercel project 1: dashboard"]
    STATIC["Static SPA (dist/)"]
    RW["Rewrites<br/>/api/* and /v1/* to Render"]
  end
  subgraph VercelB["Vercel project 2: PaySetu"]
    PSPA["Static chat UI"]
    PFN["Function api/chat.ts<br/>holds PRAHARI_API_KEY"]
  end
  subgraph Render["Render free web service (Singapore)"]
    JVM["Docker: Spring Boot JVM<br/>+ ONNX MiniLM<br/>512 MB RAM"]
  end
  subgraph Neon["Neon (serverless Postgres)"]
    PG[("Postgres + pgvector")]
  end
  PROV["Gemini / Groq APIs"]
  BR --> STATIC
  BR -- "same origin" --> RW
  RW --> JVM
  BR --> PSPA
  PSPA -- "/api/chat" --> PFN
  PFN -- "/v1 via PRAHARI_BASE_URL" --> JVM
  SDK -- "/v1" --> JVM
  JVM --> PG
  JVM --> PROV
```

| Piece | Service | Constraint and how the design copes |
|---|---|---|
| Dashboard | Vercel (`frontend/vercel.json`) | Rewrites give one origin: no CORS, cookies just work. Security headers (CSP, HSTS) set there. |
| PaySetu | Vercel (`examples/paysetu-support/vercel.json`) | The key stays in the function's environment, never in the browser. A per-visitor limit in the function (`server/visitorLimit.ts`) stops one visitor from using up the shared key. |
| Gateway | Render free plan, Docker (`deploy/render.yaml`) | **512 MB RAM**: JVM flags cap heap at 45% of RAM and trim native memory (`backend/Dockerfile`); ONNX Runtime is called directly, without Spring AI, which brought start-up peak to about 335 MB. **Sleeps after 15 min idle**: first request takes about a minute; the SPA shows a "waking up" banner (`WakeUpBanner.tsx`); an optional GitHub Action pings `/livez` (`.github/workflows/keepalive.yml`). Health check uses `/livez`, not `/readyz`, so a database blip does not restart the instance and reload the model. `DB_POOL_SIZE=5`. `PRAHARI_TRUSTED_PROXY_HOPS=4`: behind the Vercel rewrite, `X-Forwarded-For` holds client, Vercel, Cloudflare and Render entries. |
| Database | Neon free tier | Limited storage (1 GB per README) and compute; scales to zero. `MaintenanceJobs` deletes expired cache rows, old logs (30 days; demo tenant 7 days), audit events older than 180 days and idle rate-limit buckets. |
| LLMs | Simulated by default; Gemini/Groq optional | Free quotas are small. Demo playground caps real-model calls (`PRAHARI_DEMO_REAL_CALLS_PER_DAY`, default 50). |
| Local | `deploy/docker-compose.yml` | Postgres only, or the full stack with nginx as the same-origin proxy (`--profile app`), plus optional Prometheus and Grafana. |

### Key takeaways

- One public origin for humans (Vercel); the backend is reached through rewrites.
- Memory and cold starts are the two free-tier problems; both are handled explicitly.

---

## 9. Key design decisions and trade-offs

| Decision | Alternatives | Why this choice | Cost of the choice | ADR |
|---|---|---|---|---|
| **A gateway, not a library** | SDK wrapper per language | One place to enforce budgets, keys and logs across all apps and languages; apps change only a URL | An extra network hop and a service to run | `docs/QUESTIONNAIRE.md` Q1 |
| **OpenAI-compatible API** | A custom API | Every OpenAI SDK, retry and error path works unchanged; many providers already speak it | Bound to OpenAI's shape | ADR-0002 |
| **Thin provider adapters** (raw JSON pass-through) | Spring AI `ChatModel`, LangChain4j | Unknown fields (`tools`, `response_format`, vendor extensions) pass through untouched | About 300 lines of HTTP/SSE code to own | [ADR-0002](../docs/adr/0002-thin-provider-adapters.md) |
| **Postgres for everything** (cache vectors, buckets, budgets, logs) | Redis + a vector DB + a queue | Free tier allows one database; transactions span all data; fewer moving parts | Hot rows per key; rate limiting adds about 10 ms per request on a laptop | [ADR-0006](../docs/adr/0006-postgres-token-bucket.md) |
| **Redact before cache, store only redacted text** | Cache first; encrypt cache | The cache never holds PII; users with different Aadhaar numbers can share an entry safely | Answers that depend on the real value could be shared; disable caching per policy for that | [ADR-0003](../docs/adr/0003-redact-before-cache.md) |
| **Entity guard + content guard on semantic hits** | Higher threshold only; LLM judge; NER model | Measured 0% false hits on 216 must-miss pairs at 0.90 vs 48.1% without; no extra model or call | Some true paraphrases miss (recall 71.4% vs 74.6%) | [ADR-0004](../docs/adr/0004-entity-guarded-semantic-cache.md) |
| **Reserve-then-settle budgets with one conditional UPDATE** | Check then spend; locks around the call | Correct under concurrency without holding locks during an LLM call | Spend can exceed a limit by one request's estimate error | [ADR-0005](../docs/adr/0005-reserve-then-settle-budgets.md) |
| **Fallback only before the first streamed byte** | Commit headers immediately | No spliced answers from two providers | One chunk of buffering; mid-stream failures go to the client | [ADR-0007](../docs/adr/0007-fallback-before-first-byte.md) |
| **Spring MVC on virtual threads** | WebFlux + R2DBC | Plain blocking code, simple stack traces, JDBC + pgvector work as is | Pinning in native code (handled with a platform-thread pool for ONNX) | [ADR-0001](../docs/adr/0001-spring-mvc-with-virtual-threads.md) |
| **Local ONNX embeddings** (ONNX Runtime called directly, no Spring AI) | Hosted embedding API | No quota, no network hop, no extra data sharing | About 90 MB of model in a 512 MB instance | [ADR-0008](../docs/adr/0008-local-onnx-embeddings.md) |
| **HMAC-hashed API keys + short principal cache** | BCrypt per request; JWT keys | Fast verification, safe if the DB leaks | Revocation reaches other instances within the cache TTL (15 s in code) | [ADR-0009](../docs/adr/0009-hmac-api-keys.md) |
| **Single origin, cookie JWT, SPA CSRF** | Token in localStorage; CORS | No CORS; JavaScript cannot read the session | Needs rewrites; SSE through rewrites must be checked on deploy | [ADR-0010](../docs/adr/0010-single-origin-cookie-auth.md) |
| **Simulated provider + request-scoped faults** | Real providers only; global fault switch | Unlimited demo and load tests at zero cost; one visitor's outage never affects others | Canned answers | [ADR-0011](../docs/adr/0011-simulated-provider.md) |
| **Async batched request logging** | Synchronous insert; outbox/Kafka | No logging latency; overload becomes counted drops | Queued logs lost on a crash (money is settled synchronously) | [ADR-0012](../docs/adr/0012-async-batched-request-logging.md) |

ADRs that PR #15 changed carry a dated "Update (2026-12, PR #15)" note with the new values and
the reason. If an ADR and the code ever disagree, the code is the truth; the LLD gives the
current values.

### Key takeaways

- Most decisions trade a little peak performance for simplicity and zero cost.
- The safety decisions (redact before cache, entity guard, reserve/settle) are the core of the design.

---

## 10. Scalability

The gateway process keeps no request state between requests apart from short-lived in-memory
caches (API key principals 15 s, user sessions 10 s, budget limits 30 s, prices 5 min), so you
can run several instances behind a load balancer. All shared state is in Postgres, so rate
limits and budgets stay correct across instances.

What limits scale first, from the load test and the docs:

| Bottleneck | Why | Next step |
|---|---|---|
| Rate-limit row per key | Every request for one key updates the same `rate_limit_buckets` row (about 10 ms average in the load test) | An in-memory pre-check, or Redis with a Lua token bucket (ADR-0006) |
| Budget rows per key | Reserve and settle update the same `budget_periods` rows | Batch settlements or shard by key |
| Embedding CPU | MiniLM runs on at most 2 platform threads; on a miss with 20–40 concurrent users it dominated overhead | A separate embedding service or GPU |
| DB connection pool | Hikari pool size (10 default, 5 on Render) caps concurrent queries | Larger pool on a bigger database |
| Request logs in Postgres | One insert per request (batched) | A queue feeding an analytics store (`docs/QUESTIONNAIRE.md` Q2) |
| Live events | At most 20 open dashboards per tenant per instance, each with a virtual thread | Fine for dashboards; a pub/sub bus for many instances (events are per instance today) |

Note: live events and the principal caches are **per instance**. With several instances, a
dashboard sees only requests handled by the instance it is connected to.

### Key takeaways

- Horizontal scaling works because state is in Postgres.
- Hot rows per key are the first limit; the docs name the switch point.

---

## 11. Security model

| Area | Mechanism | Code |
|---|---|---|
| Gateway callers | API key `pk_live_` + 8-char lookup id + 32-char secret; HMAC-SHA-256 with a pepper; constant-time compare; plaintext shown once | `tenancy/ApiKeyService` |
| Dashboard users | BCrypt (cost 12) passwords; JWT (HS256, 8 h) in `prahari_session` cookie: HttpOnly, SameSite=Strict, Secure in production | `admin/auth/*` |
| Session revocation | `users.token_version` in every token; logout and password change bump it; role and tenant status re-read from DB on each request (cached 10 s) | `UserSessions`, `SessionCookieFilter` |
| CSRF | SPA mode: `XSRF-TOKEN` cookie echoed as `X-XSRF-TOKEN`; required for login and demo sign-in too; `/v1/**`, `/api/v1/ask/**` and `/api/v1/demo/**` are exempt (no session used). With `PRAHARI_DEMO_ENABLED=false` only the demo scenarios stay exempt, so the Playground then needs a session and the token | `SecurityConfig` |
| Authorization | Writes need `OWNER` or `ADMIN` (`@PreAuthorize`); `VIEWER` is read-only | `admin/*Controller` |
| Tenant isolation | Tenant ID comes only from the key or session; every query filters by it; cache lookups are per tenant and scope | All repositories, `ResponseCache` |
| Brute force | Login: 10/min per client IP and 5 failures/min per account; constant-time path for unknown emails | `AuthController` |
| Client IP | Only the `X-Forwarded-For` entry added by trusted proxies is used (`PRAHARI_TRUSTED_PROXY_HOPS`: code default 1, 4 in production). The admin-only `GET /api/v1/network-check` shows the forwarding headers and resolved IP, so the hop count is set from evidence | `ClientIpResolver`, `NetworkCheckController` |
| Secrets | From environment only; production (`PRAHARI_SECURE_COOKIES=true`) refuses missing, short (< 32 bytes), reused or default secrets | `SecretsCheck` |
| Input limits | Body ≤ 1 MiB (read without buffering more), ≤ 200 messages, `n = 1` | `ChatCompletionsController`, `GatewayService.validate` |
| Privacy | Redacted cache and logs; content in logs only with `store_content`; live events never carry text or key IDs; error messages never contain upstream text or values | `GatewayService`, `LiveEvent`, `RoutingService` |
| Metrics | Served on the internal management port 9091, never public | `application.yml` |
| Demo isolation | Faults and circuit breakers are per demo run; demo budget resets hourly; demo endpoints rate-limited per IP and globally | `demo/*`, `MaintenanceJobs` |
| Supply chain | CodeQL, gitleaks over full history, Dependabot | `.github/` |

### Key takeaways

- Two kinds of callers, two auth mechanisms: keys for programs, cookies for people.
- Privacy is enforced by what is never written, not only by access control.

---

## 12. Failure modes

| Failure | What happens | Code |
|---|---|---|
| One provider down | Retryable errors fall back to the next provider; after enough failures its circuit opens for 15 s and it is skipped | `RoutingService` |
| Provider misconfigured (our key or model rejected: 401/402/403/404) | Treated as retryable, so another provider can serve; if the chain ends on such a failure (the last provider's error decides), `502 all_providers_failed` | `ProviderException.isProviderConfigFault` |
| All providers down | `503 all_providers_failed` with `Retry-After` when available; budget hold released | `RoutingService.execute` |
| Provider rejects the request (400, 413, 422...) | Returned at once with the provider's 4xx status, `type: upstream_error`; no fallback, breaker not tripped | `RoutingService.execute` |
| Provider stalls | 60 s for a non-streaming call; 30 s idle or 5 min total for a stream | `OpenAiCompatibleProvider` |
| Provider fails mid-stream | In-band `error` event then `[DONE]`; logged as 502; tokens generated so far estimated and charged | `GatewayService.callStreaming` |
| Client disconnects mid-stream | Upstream closed; logged as `499 client_disconnected`; generated tokens charged | `GatewayService.callStreaming` |
| Cache or embedder fails | Request continues to the provider with outcome `bypass` (reason `cache_error`); a cache write failure only logs a warning | `GatewayService.lookupCache`, `maybeStore` |
| Embedding model missing at start-up | Falls back to the lexical hashing embedder (vectors tagged with their model, so they never mix) | `EmbeddingConfig` |
| Embedder overloaded | Its bounded queue (256) rejects work at once; the gateway skips the cache | `LocalOnnxEmbeddingProvider` |
| Database down | Auth of uncached keys, rate limits, budgets fail: `500 internal_error` in the OpenAI envelope with the `x-prahari-request-id` header (key-lookup errors are caught by `GatewayExceptionHandler`'s catch-all, the rest by the pipeline). `/readyz` goes not-ready; `/livez` stays up, so Render does not restart-loop | `application.yml`, `render.yaml` |
| Budget settle fails after the answer | The answer still goes out; the hold stays for the sweeper | `GatewayService.settle` |
| Crash with an open budget hold | `budget_reservations` row remains; the sweeper releases holds older than 15 min, every 5 min | `BudgetService.releaseStaleReservations` |
| Very slow request settles after the sweeper | Actual cost is still recorded (only the hold part is skipped) | `BudgetService.settle` |
| Request-log queue full | Entries dropped and counted (`prahari_request_logs_dropped_total`) | `RequestLogWriter.submit` |
| A log row the DB rejects | Batch retried row by row; only bad rows are lost and counted | `RequestLogWriter.writeSafely` |
| Crash with queued logs | Queued entries lost (accepted trade-off) | ADR-0012 |
| Slow dashboard browser | Its own bounded queue fills and drops events; other dashboards and requests are unaffected | `LiveEvents` |
| Shutdown | Live streams end first, then the web server drains requests (graceful, 15 s per phase), then the log writer flushes | `SmartLifecycle` phases |

### Key takeaways

- The cache is an optimisation: its failure never fails a request.
- Money paths (budgets) are synchronous and crash-safe; analytics paths (logs, events) are best effort.

---

## 13. Measured results

Only numbers from `README.md` "Measured results", `evals/results/` and `loadtest/results/`.

| What | Result | Source |
|---|---|---|
| Semantic cache false-hit rate without the guard, threshold 0.90 | 48.1% (104 wrong answers / 216 must-miss pairs) | `evals/results/cache-eval.md` |
| Same, with the guard | 0% on 216 negatives; 4.8% (1/21) on the held-out set | same |
| Hit rate on true paraphrases at 0.90 | 71.4% with guard (74.6% without); 60.0% on the held-out set | same |
| PII precision / recall | Dev set: 99.9% / 99.9% on 770 synthetic entities across 9 types, 0/160 false detections on look-alikes. Held-out set (accounts and addresses): 100% / 96.8%, 0/12 false detections | `evals/results/pii-eval.md` |
| Person names (opt-in model) | Held-out set: 96.6% precision, 90.3% recall (28 of 31 names), F1 0.933. Dev set: 95.1% / 86.7% | `evals/results/names-eval.md` |
| Ask Prahari search: a section with the answer in the top 5 | 80.0% (24 of 30) on the held-out set, MRR@10 0.646; 90.9% on the dev set | `evals/results/ask-eval.md` |
| Throughput (simulated provider) | 218 req/s average, 41,723 requests, 0 errors | `loadtest/results/local-2026-12-10.md` |
| Gateway overhead on a miss | p95 207 ms, p50 61 ms (40 concurrent users, one laptop) | same |
| Cache hit latency | p95 33 ms, p50 13 ms vs about 700 ms provider | same |
| Mean stage times in the load test | provider 698.8 ms, cache lookup 10.4 ms, rate limit 9.7 ms, cache store 6.7 ms, budget reserve 3.2 ms, PII 0.03 ms, auth 0.02 ms | same |
| Tests and coverage | 808 backend (300 are randomised repeats of the streaming output-guard tests) + 80 frontend + 38 chatbot tests, plus 5 eval suites; 92.9% line coverage of the core packages (gateway, gateway.web, cache, pii, budget, provider, ratelimit), 91.7% overall | README |

How to read these:

- The load test used the simulated provider, so it measures **gateway overhead**, not real
  model latency.
- Most "unique" prompts in the miss scenario were close to each other and were
  `guard_blocked` (2,537 requests), which shows the guard working under load.
- The held-out cache set was never used for tuning; its 4.8% is the honest estimate of the
  guard's real-world false-hit rate.

### Key takeaways

- The entity guard's value is measured, not assumed.
- Performance numbers are laptop numbers; they show where time goes, not production capacity.
