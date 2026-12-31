# Prahari AI

**Prahari AI: the guard between your app and the LLM.**

An open-source, OpenAI-compatible LLM gateway. It cuts AI bills, stops personal-data leaks, and survives provider outages. Teams change one line, the base URL, and every LLM call is protected.

![Prahari AI landing page: the headline next to an inspection slip that shows an Aadhaar number masked before the model saw it and restored in the reply](docs/images/landing.png)

**Try it live:**

| | Link |
|---|---|
| Landing page, live demo and docs | https://prahari-ai-sigma.vercel.app |
| 6-minute video tour, with chapters | https://prahari-ai-sigma.vercel.app/#tour |
| User guide: every screen, setting and error, step by step | https://prahari-ai-sigma.vercel.app/guide ([PDF](https://prahari-ai-sigma.vercel.app/prahari-ai-user-guide.pdf)) |
| Live demo (three scripted scenarios) | https://prahari-ai-sigma.vercel.app/demo |
| Dashboard (read-only demo viewer, one click) | https://prahari-ai-sigma.vercel.app/login |
| PaySetu, an example support chatbot that calls the LLM through Prahari | https://paysetu-support.vercel.app |

## Check the masking in two minutes

No database, API key or model needed. This runs the gateway's own masking code with the network off:

```bash
docker build -f benchmark/Dockerfile -t prahari-mask .
echo "Aadhaar 2345 6789 0124, PAN ABCPE1234F, password is Rain@2020" | docker run --rm -i --network none prahari-mask
```

```
Aadhaar [AADHAAR_1], PAN [PAN_1], password is [SECRET_1]
```

| Evidence | Where |
|---|---|
| See it happen: what the customer typed, what the AI received | [Live demo](https://prahari-ai-sigma.vercel.app/demo), PII scenario ([screenshot](docs/images/demo-pii.png)) |
| A test that reads the exact request the provider receives and finds no raw value | [`PiiNeverLeavesIntegrationTest`](backend/src/test/java/ai/prahari/integration/PiiNeverLeavesIntegrationTest.java) |
| Precision and recall for each data type, with every miss listed | [Personal data](evals/results/pii-eval.md), [passwords and keys](evals/results/secrets-eval.md), [names](evals/results/names-eval.md) |
| Drawerrr data-leakage benchmark, public cases | [Result](benchmark/results/public-text.md); rerun it with `docker run --rm --network none prahari-mask benchmark` |
| Files in and out, private cases, or no Docker | [benchmark/README.md](benchmark/README.md) |

The whole product (gateway, PostgreSQL and dashboard) also starts with one command. The first build takes about 4 minutes; then open http://localhost:3000/demo:

```bash
docker compose -f deploy/docker-compose.yml --profile app up --build
```

### What Prahari protects

| Protected in prompts | Not protected |
|---|---|
| Aadhaar, PAN and GSTIN | Passport, voter ID, driving licence, foreign IDs such as SSN |
| Payment cards, UPI IDs, IFSC codes, labelled bank account numbers | IBANs, CVVs, card PINs, one-time codes |
| Indian mobile numbers, emails, postal addresses with a PIN code | Landlines, foreign phone numbers, IP addresses, dates of birth |
| Each policy's own deny-list terms | Sensitive facts described in words, such as an illness |
| Opt-in: passwords, API keys, tokens, JWTs and private keys, by label or known format | Secrets with neither, split into pieces, or encoded without a label |
| Opt-in: person names (needs the name model) | Data an agent sends through its own tools: Prahari does not run or approve tool calls |

Hosted at zero cost: Render free tier for the backend, Neon for Postgres, Vercel for both frontends. The backend sleeps when idle, so the first request after a quiet spell takes about a minute while it wakes up; the pages show a banner while that happens.

---

## The problem

Every company that ships GenAI features meets the same three problems:

- **Cost.** Support bots and copilots answer the same questions again and again. Each repeat is a paid LLM call, and no team has a spend limit.
- **Privacy.** Users paste Aadhaar, PAN, phone numbers and UPI IDs into prompts. Those prompts go to a third-party model provider.
- **Reliability.** When the provider returns 503s or rate limits, the AI feature goes down with it.

Each team usually patches these inside its own service. Prahari solves them once, at the gateway.

General-purpose LLM gateways such as LiteLLM, Portkey, Kong AI Gateway and Cloudflare AI Gateway already exist. Prahari goes deeper on two things: a semantic cache that is measured to be safe for amounts, dates and IDs, and PII detection built for Indian identifiers. See [how it compares](docs/QUESTIONNAIRE.md) (questions 37 and 38).

## 30-second tour of the live demo

The demo page runs three scripted scenarios. Each one sends real requests through the real pipeline. It uses simulated providers, so it never spends API quota, but every latency shown is measured.

| Scenario | What you see |
|---|---|
| **Cache** | Ask a question (provider, about 700 ms). Ask again (exact cache hit: about 10 ms on a laptop, 100 to 300 ms on the free hosted demo). Reword it (semantic hit). Then send "Please transfer ₹500 to Ravi today" followed by the ₹5000 version: the prompts are almost identical (similarity above 0.99), and the **entity guard refuses the hit** because the amount differs. |
| **PII** | A message with Aadhaar, PAN, phone and UPI ID. Side by side: what the provider received (`[AADHAAR_1]`, `[PAN_1]` ...) and what the user got back (real values restored). |
| **Outage** | The primary provider fails for this run only. The first requests fall back to the secondary provider. After 5 failures the circuit breaker opens, and the failing provider is skipped without a network call. All 6 requests succeed. |

**Cache scenario.** The ₹5000 request is almost identical to the cached ₹500 one (99.6% similar), and the entity guard refuses the reuse:

![Live demo, cache scenario: the cached ₹500 question and the new ₹5000 question side by side, the cache refusing the match, and a summary of the run](docs/images/demo-cache.png)

**PII scenario.** What the customer typed, what the AI provider received, what it answered, and what the customer got back:

![Live demo, PII scenario: Aadhaar, PAN, phone and UPI ID replaced by placeholders before the provider call and restored in the answer](docs/images/demo-pii.png)

The read-only dashboard then shows those requests: cost, savings, cache outcome, redactions, and a per-stage timing breakdown for each request.

## See it in a real app

[`examples/paysetu-support`](examples/paysetu-support) is a customer-support chatbot for a fictional payments app. Its server calls the LLM through Prahari with the standard OpenAI SDK. A side panel explains what Prahari did for each message: PII masked, cache hit or refusal, provider, latency and cost.

```
Customer ──> PaySetu chatbot (server holds the key) ──> Prahari ──> Gemini / Groq / simulated
```

![PaySetu chatbot: an answer from Groq with Aadhaar and PAN masked, and the side panel showing each step Prahari took and the message exactly as the AI received it](docs/images/chatbot.png)

## One-line integration

```python
from openai import OpenAI

client = OpenAI(
    base_url="https://<your-prahari-host>/v1",  # the only change
    api_key="pk_live_...",                      # a Prahari key
)

reply = client.chat.completions.create(
    model="prahari/smart",
    messages=[{"role": "user", "content": "How do I reset my password?"}],
)
```

Streaming, usage reporting and the error format are unchanged, so existing SDK retry logic keeps working. Every response carries headers that explain what the gateway did:

| Header | Meaning |
|---|---|
| `x-prahari-request-id` | ID to find the request in the dashboard |
| `x-prahari-cache` | `miss`, `exact`, `semantic`, `guard_blocked` or `bypass`. `guard_blocked` means that a close stored answer was refused because a detail differed, and the AI answered instead; the request itself was not blocked |
| `x-prahari-cache-similarity` | Similarity of the cache match or best candidate |
| `x-prahari-provider` | Provider that answered (`cache` on a hit) |
| `x-prahari-redactions` | Number of personal-data values masked |
| `x-prahari-redaction-types` | Masked types and counts, never values, e.g. `AADHAAR=1,PAN=1` |
| `x-prahari-output-guard` | Only when the policy's output guard changed the answer: `mask=N` or `replace=N` (not on streams) |
| `x-prahari-cost-inr` | Cost of the call in INR, at list price (non-streaming only) |
| `x-prahari-fallbacks` | Number of failed or skipped provider attempts before success |
| `x-prahari-redacted-prompt` | Only when the request sent `x-prahari-show-redacted: true`: the last user message exactly as the provider received it, after masking, base64url-encoded UTF-8 (at most 2,000 characters; `x-prahari-redacted-prompt-truncated: true` when cut) |

Callers can make behaviour stricter per request, never looser: `x-prahari-cache-control: no-store` and `x-prahari-pii-mode: redact|block`. `x-prahari-show-redacted: true` asks for the masked copy of the message. The caller already has the raw text, so the echo reveals nothing new; it lets an app show what left for the provider.

## Features

**Cost**
- Exact cache on a canonical hash of the request.
- Semantic cache on pgvector, with an **entity guard**: a hit needs similar wording *and* identical numbers, amounts (with their scale, unit and currency), dates, IDs, names and negations, *and* no swapped words next to shared ones ("shipping policy" vs "return policy").
- Per-key daily and monthly budgets in INR, with reserve-then-settle accounting that cannot overspend under concurrency.
- Per-key token-bucket rate limits (requests per minute and tokens per minute).
- Cost and savings per request, estimated at list price.

**Privacy**
- Detects Aadhaar (Verhoeff checksum), PAN (holder-type check, including the PAN inside a GSTIN), payment cards (Luhn), UPI IDs, IFSC codes, Indian mobile numbers and emails, also when written with Devanagari or fullwidth digits.
- Detects labelled bank account numbers, postal addresses that end in a PIN code, and each policy's own deny-list of terms (client or project names).
- Opt-in: passwords, API keys, access tokens, JWTs and private keys, found by label or by known format ([ADR-0017](docs/adr/0017-opt-in-secret-detection.md)).
- Opt-in: person names, found by a small NER model (distilbert-NER, int8) running in-process. Off by default because it adds about 110 MB of memory and about 0.4 s per message on the free plan; when a policy needs names and the model is not ready, the request is refused, never sent unmasked ([ADR-0015](docs/adr/0015-opt-in-person-name-detection.md)).
- Replaces them with placeholders before the provider call and restores them in the response, including in streams where a placeholder is split across chunks.
- Per-key policy: `REDACT`, `BLOCK` or `ALLOW`.
- Output guard: each policy can ban phrases from answers, such as a competitor or "guaranteed returns". They are masked, or the whole answer is replaced with the policy's safe reply (`finish_reason: content_filter`), also in streams where a phrase is split across chunks ([ADR-0016](docs/adr/0016-output-guard.md)).
- The cache and the logs store only redacted text, and prompt/response text only when the policy allows it.

**Reliability**
- Model aliases (`prahari/fast`, `prahari/smart`) map to ordered provider chains.
- Fallback on retryable errors only (timeouts, 408, 429, 5xx, connection failures, and 401/402/403/404, which point to the gateway's own provider key or model name); other 4xx errors (the request itself is wrong) return at once.
- One circuit breaker per provider (Resilience4j).
- Streaming fallback before the first token; after that, errors are reported in-stream.

**Ask Prahari (docs assistant)**
- **Juno**, the assistant's name on the site: a panel on the public pages opened from the header, from **Ask Juno** in the bottom bar on phones and tablets, or with Cmd/Ctrl+K, that answers questions about Prahari from its own documentation, with numbered citations that link to the section on GitHub.
- Hybrid search: Lucene BM25 plus MiniLM embeddings, fused by reciprocal rank. It works without any model.
- Written answers call the model through Prahari itself with the `docs-bot` key, so they are masked, cached, budgeted and logged like any app's. Answers without a valid citation are not shown, and questions far from every section never reach the model.

**Observability and operations**
- Request log with stage timings, attempts, tokens, cost, cache outcome and redaction counts.
- Prometheus metrics, health and readiness probes, graceful shutdown.
- Dashboard: overview, live request feed (SSE), request explorer with a stage waterfall, API keys and budgets, policies, playground.
- Audit log of every admin change.

![Dashboard overview: requests, cache hit rate, savings, spend, latency, PII values masked and failovers, with charts](docs/images/dashboard-overview.png)

![Request detail: latency, cost, masked PII types, the time spent in each pipeline stage and the provider attempts](docs/images/request-detail.png)

## Architecture

```mermaid
flowchart LR
  subgraph Clients
    A[App using OpenAI SDK]
    R[Visitor browser]
  end
  subgraph Vercel
    FE[React SPA<br/>dashboard + demo]
  end
  subgraph Render
    GW[Prahari gateway<br/>Spring Boot, Java 21]
  end
  DB[(PostgreSQL + pgvector<br/>Neon)]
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

Every chat completion runs the same ordered pipeline:

```mermaid
flowchart LR
  A[Authenticate key] --> B[Validate] --> C[Rate limit] --> D[Redact PII]
  D --> E{Exact cache}
  E -- hit --> J[Output guard<br/>Restore PII]
  E -- miss --> F{Semantic cache<br/>+ entity guard}
  F -- hit --> J
  F -- miss --> G[Reserve budget] --> H[Route + fallback<br/>circuit breakers] --> I[Settle budget<br/>store in cache] --> J
  J --> K[Response + headers]
  K -.async.-> L[Request log, metrics, live event]
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full design and [docs/adr](docs/adr) for the decisions behind it.

## Measured results

> Cache eval measured on 2026-12-11, PII and secret evals on 2026-12-31, person-name eval on 2026-12-15, docs-search eval on 2026-12-31, load test on 2026-12-10. Evals: `evals/results/`. Load test: `loadtest/results/local-2026-12-10.md` (one laptop, simulated provider; read overhead, not totals).

| What | Result | How it was measured |
|---|---|---|
| Semantic cache false-hit rate, **without** entity guard | 48.1% at 0.90 (104 wrong answers / 216 negatives) | `evals/` labelled prompt pairs |
| Semantic cache false-hit rate, **with** entity guard | 0% on 216 negatives (incl. lakh vs crore, swapped names, DD/MM vs MM/DD, shipping vs return policy); 4.8% (1/21) on a held-out set never used for tuning | same dataset |
| Semantic cache hit rate on true paraphrases | 71.4% at 0.90 (74.6% without guard); 60.0% on the held-out set | same dataset |
| PII precision / recall (per type) | 99.9% / 99.9% on 770 synthetic entities across 9 types, 0/160 false detections on look-alikes (dev set); on a 40-case hand-written held-out set for bank accounts and addresses, 100% precision and 96.8% recall (30 of 31), 0/12 false detections | `evals/` PII sets |
| Passwords and keys (opt-in) | 100% precision and recall on a 42-case held-out set (25 secrets, 17 look-alikes) committed before the detector; same author, so a sanity check, not a benchmark: later code reviews still found missed forms | `evals/` secret sets |
| Person names (opt-in model) | 96.6% precision, 90.3% recall (28 of 31 names), 1 false detection, on a 40-case held-out set written before any model was tried; 95.1% / 86.7% on the dev set | `evals/` name sets |
| Ask Prahari search: a section holding the answer in the top 5 | 80.0% (24 of 30) on a held-out set written before the search code, MRR@10 0.646; 90.9% on the dev set | `evals/` docs questions |
| Throughput (simulated provider) | 218 req/s average, 41,723 requests, 0 errors | k6, `loadtest/` |
| Gateway overhead p95 (cache miss) | 207 ms (p50 61 ms) under 40 concurrent users on a laptop | k6 vs provider latency |
| Cache hit latency p95 | 33 ms (p50 13 ms) vs ~700 ms provider call | k6 |
| Automated tests / line coverage | 808 backend (300 are randomised repeats of the streaming output-guard tests) + 80 frontend + 38 chatbot, plus 5 eval suites / 92.9% of the core packages (gateway, gateway.web, cache, pii, budget, provider, ratelimit), 91.7% overall | `./mvnw verify`, JaCoCo |

## Quickstart (local)

Requirements: Java 21, Node 22 or newer (Vite 8 needs ^20.19 or >=22.12; CI uses 22), Docker. For a guided walkthrough of every feature, follow [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md).

```bash
# 1. Database (PostgreSQL 16 + pgvector)
docker compose -f deploy/docker-compose.yml up -d postgres

# 2. Embedding model for the semantic cache (~90 MB, checksum-verified)
./scripts/fetch-embedding-model.sh
# optional, only for person-name detection (PRAHARI_PII_NAMES_ENABLED=true)
./scripts/fetch-name-model.sh

# 3. Backend on :8080. The demo API key is printed once in the log.
cd backend
PRAHARI_PRINT_DEV_KEY=true \
PRAHARI_ADMIN_EMAIL=admin@prahari.local PRAHARI_ADMIN_PASSWORD=change-me-please \
./mvnw spring-boot:run

# 4. Frontend on :5173 (proxies /api and /v1 to :8080)
cd ../frontend
npm install
npm run dev
```

Call the gateway:

```bash
curl -s http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer pk_live_..." \
  -H "Content-Type: application/json" \
  -d '{"model":"prahari/fast","messages":[{"role":"user","content":"My Aadhaar is 2345 6789 0124. How do I update KYC?"}]}' \
  -D - 
```

Run it twice: the second response has `x-prahari-cache: exact`.

To run the whole stack in containers instead:

```bash
docker compose -f deploy/docker-compose.yml --profile app up --build                            # dashboard :3000, backend :8080
docker compose -f deploy/docker-compose.yml --profile app --profile observability up --build    # + Prometheus :9090, Grafana :3001
```

Scripts that sign in to the dashboard API need the CSRF token, also for login: call `GET /api/v1/auth/csrf`, then send the `XSRF-TOKEN` cookie value back as the `X-XSRF-TOKEN` header. Prometheus metrics are served only on the management port (9091), never on the public port.

## Configuration

All settings are environment variables (see `backend/src/main/resources/application.yml`; the log retention default lives in `observability/MaintenanceJobs.java`).

| Variable | Default | Purpose |
|---|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/prahari` | PostgreSQL (needs the `vector` extension) |
| `SPRING_DATASOURCE_USERNAME` / `_PASSWORD` | `prahari` / `prahari` | Database credentials |
| `DB_POOL_SIZE` | `10` | Hikari pool size |
| `PORT` | `8080` | HTTP port |
| `MANAGEMENT_PORT` | `9091` | Internal port for `/actuator/prometheus` and health details; never expose it publicly |
| `SPRINGDOC_ENABLED` | `true` | Serves Swagger UI at `/api/v1/docs` and the OpenAPI spec. Set `false` to hide the API description |
| `LOG_FORMAT` | *(plain)* | Set to `ecs` or `logstash` for JSON logs |
| `PRAHARI_SECURITY_KEY_PEPPER` | dev value | Server secret mixed into API-key hashes, at least 32 bytes. **Required in production.** |
| `PRAHARI_SECURITY_JWT_SECRET` | dev value | Dashboard session signing key, at least 32 bytes and different from the pepper. **Required in production.** |
| `PRAHARI_SECURE_COOKIES` | `false` | Set `true` behind HTTPS. Also marks a production instance: it then refuses to start with missing, short, reused or default secrets. Generate each with `openssl rand -base64 48`. |
| `PRAHARI_TRUSTED_PROXY_HOPS` | `1` | How many proxies in front of the app append to `X-Forwarded-For`. Per-IP limits use the address that many entries from the right, so clients cannot spoof it. If it is set too low, every visitor shares one per-IP bucket. The live deployment uses `4` (client, Vercel, Cloudflare, Render); read the right value from the admin-only `/api/v1/network-check` ([docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)). |
| `PRAHARI_INR_PER_USD` | `88.0` | Exchange rate for list-price cost in INR |
| `PRAHARI_EMBEDDING_PROVIDER` | `local` | `local` (ONNX MiniLM) or `hashing` (lexical, for tests) |
| `PRAHARI_EMBEDDING_MODEL_DIR` | `models/all-MiniLM-L6-v2` | Directory with `model.onnx` and `tokenizer.json` |
| `PRAHARI_PII_NAMES_ENABLED` | `false` | Load the person-name model so policies can mask `PERSON`. Adds about 110 MB of memory and about 0.4 s per short message on a 0.1 CPU host |
| `PRAHARI_PII_NAMES_MODEL_DIR` | `models/distilbert-NER` | Directory with `model_int8.onnx`, `tokenizer.json` and `config.json` (`scripts/fetch-name-model.sh`) |
| `GEMINI_ENABLED` / `GEMINI_API_KEY` | `false` / empty | Gemini via its OpenAI-compatible endpoint (free tier works; on a 429 the next provider in the chain answers) |
| `GROQ_ENABLED` / `GROQ_API_KEY` | `false` / empty | Groq |
| `GEMINI_MODEL` / `GROQ_MODEL` | `gemini-flash-latest` / `openai/gpt-oss-20b` | Upstream model names for the real providers |
| `PRAHARI_DEMO_ENABLED` | `true` | The public demo: scenarios, the read-only demo viewer and the Playground without sign-in. With `false`, the Playground works only for signed-in users |
| `PRAHARI_DEMO_REAL_CALLS_PER_DAY` | `50` | Real-provider calls from the public playground: a global token bucket of this size that refills over 24 hours (rolling, not reset at midnight) |
| `PRAHARI_REQUEST_LOG_RETENTION_DAYS` | `30` | Request logs of every tenant older than this are deleted; demo traffic is kept for fewer days |
| `PRAHARI_AUDIT_RETENTION_DAYS` | `180` | Admin audit events older than this are deleted |
| `PRAHARI_ADMIN_EMAIL` / `PRAHARI_ADMIN_PASSWORD` | empty | Creates or updates the owner account on start (password 12 to 72 chars) |
| `PRAHARI_PRINT_DEV_KEY` | `false` | Log the demo API key once when it is created (local use only) |
| `PRAHARI_ASK_ENABLED` | `true` | Ask Prahari, the docs assistant on the public pages, named Juno there (`/api/v1/ask`) |
| `PRAHARI_ASK_MODEL` | `prahari/smart` | Model alias for written answers. Without a real provider behind it, Ask Prahari only searches |
| `PRAHARI_ASK_ANSWERS_PER_DAY` | `200` | Written answers per day for all visitors together (rolling); searches are not counted |

Model aliases and their provider chains are set under `prahari.routes` in `application.yml`. By default `prahari/fast` uses the two simulated providers, and `prahari/smart` routes Groq, then Gemini, then `simulated-primary` (Groq first because it answered in about 1 s on the free tiers, Gemini in 11 to 47 s; ADR-0007). A provider without an enabled key is skipped; once any real provider is available, the simulated entry is dropped from that chain, so real traffic never falls back to canned answers. Set `GEMINI_MODEL` or `GROQ_MODEL` to change the models.

To add another provider with an OpenAI-compatible API, no code is needed. In `application.yml`, add an entry with `enabled`, `base-url` and `api-key` under `prahari.providers`, then name that provider and its model in a chain under `prahari.routes`, and restart. An API with another format needs a new Java class that implements `LlmProvider`.

## Project structure

```
prahari-ai/
├── backend/            Spring Boot gateway (Java 21, Maven wrapper)
│   └── src/main/java/ai/prahari/
│       ├── gateway/        /v1 controller, pipeline (GatewayService), SSE writer
│       ├── provider/       adapters, simulated provider, routing + circuit breakers
│       ├── cache/          exact + semantic cache, entity fingerprint, content guard
│       ├── pii/            detectors, checksums, redaction, streaming restore
│       ├── guard/          output guard: banned phrases in answers, also in streams
│       ├── embedding/      local ONNX and hashing embeddings
│       ├── ratelimit/      PostgreSQL token bucket
│       ├── budget/         reserve/settle budgets, pricing
│       ├── tenancy/        tenants, API keys, policies, bootstrap
│       ├── admin/          dashboard API, auth, audit
│       ├── demo/           live demo scenarios and playground
│       ├── ask/            Ask Prahari: docs search (Lucene + MiniLM) and cited answers
│       ├── observability/  request log writer, live events, maintenance jobs
│       └── common/         properties, errors, ClientIpResolver, SecretsCheck
├── frontend/           React 19 + TypeScript + Vite + Tailwind (dashboard and public pages)
├── examples/
│   └── paysetu-support/  example customer chatbot (OpenAI SDK, Vercel Function)
├── benchmark/          masking without the server, and the data-leakage benchmark adapter
├── evals/              cache-safety, PII and docs-search datasets, generators, results
├── loadtest/           k6 script and laptop results
├── learnings/          newcomer guide: functional overview, prerequisites, HLD, LLD
├── deploy/             docker-compose, Render blueprint, nginx, Prometheus/Grafana
├── scripts/            helper scripts (model downloads, docs bundle for Ask Prahari, user guide PDF)
├── .github/            CI, CodeQL, Dependabot, keepalive workflows
└── docs/               architecture, ADRs, local testing, deployment, questionnaire, plan
```

## Tech stack

- **Backend:** Java 21, Spring Boot 4.2 (MVC on virtual threads), Spring Security, JDBC (`JdbcClient`), Flyway, Resilience4j, Caffeine, ONNX Runtime + DJL tokenizer (local embeddings), Apache Lucene (docs search), Micrometer + Prometheus, springdoc-openapi.
- **Data:** PostgreSQL 16 + pgvector (HNSW index).
- **Frontend:** React 19, TypeScript, Vite, Tailwind CSS 4, TanStack Query, React Router, Zod, Recharts.
- **Testing:** JUnit Jupiter 6, AssertJ, Testcontainers, WireMock, jqwik, ArchUnit, Vitest, Testing Library.

## Deployment (zero cost)

| Part | Service | Free-tier caveat |
|---|---|---|
| Frontend | Vercel | `/api/*` and `/v1/*` are rewritten to the backend, so the browser sees one origin |
| Backend | Render (Docker) | Sleeps after 15 minutes idle; the first request takes about a minute. The UI shows a "waking up" banner. 512 MB RAM. |
| Database | Neon PostgreSQL | 1 GB storage and limited compute hours; scales to zero when idle. Maintenance jobs keep data small. |
| Chatbot | Vercel (second project, root `examples/paysetu-support`) | Its server function holds the Prahari key |
| LLMs | Simulated by default; Gemini and Groq free tiers optional | Free quotas are small and change often. The public playground caps real calls. |

An optional GitHub Actions workflow (`.github/workflows/keepalive.yml`) pings `/livez` every 10 minutes when the `BACKEND_URL` repository variable is set. Step-by-step instructions: [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Roadmap and non-goals

Not in v1, by design: prompt-injection classifier, MCP server, SSO, Kubernetes deployment, billing, multimodal requests, caching of tool-call responses, OpenTelemetry tracing, PostgreSQL row-level security. See [docs/PLAN.md](docs/PLAN.md).

## Documentation

- [User guide](https://prahari-ai-sigma.vercel.app/guide): use the product, step by step
- [Learnings: start here if you are new](learnings/README.md) (functional overview, prerequisites, HLD, LLD)
- [Run and test locally, end to end](docs/LOCAL_TESTING.md)
- [Deploy for free (Neon, Render, Vercel)](docs/DEPLOYMENT.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Architecture decision records](docs/adr)
- [Product and engineering plan](docs/PLAN.md)
- [Questionnaire](docs/QUESTIONNAIRE.md)
- [PaySetu example chatbot](examples/paysetu-support/README.md)
- [Contributing](CONTRIBUTING.md) · [Security policy](SECURITY.md)

## License

MIT. See [LICENSE](LICENSE).
