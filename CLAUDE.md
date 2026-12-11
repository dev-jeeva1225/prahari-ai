# Prahari AI

OpenAI-compatible LLM gateway: Indian PII redaction, exact + entity-guarded semantic cache, budgets, rate limits, provider failover, React dashboard. Portfolio project of Jeevan Allu, built to run at zero cost.

New to the repo? Read `learnings/README.md` first: the functional overview, prerequisites, HLD and LLD written for newcomers. `docs/ARCHITECTURE.md` is the precise reference.

## Hard rules

- **Identity:** strictly use `Jeevan Allu <allujeevan1225@gmail.com>` for every commit (set in repo-local git config) and the GitHub user `dev-jeeva1225` for every `gh` command and push (`gh auth switch --user dev-jeeva1225`).
- **`main` is protected:** changes go through a pull request (squash merge, required checks). Never push to `main`. Ask the user before pushing a branch or opening a PR. Never merge PRs; the user merges.
- **PR descriptions:** never add a "Generated with Claude Code" line. Commits keep the `Co-Authored-By` trailer.
- **Secrets:** never read, print or commit `.env`, `.env.local` or API keys. The user types keys into `.env` / Render / Vercel. Never ask for a key in chat.
- **Data:** synthetic data only. Valid-looking Aadhaar numbers must be generated with `Checksums.verhoeffCheckDigit`; never use real personal data.
- **Honest numbers:** README "Measured results" come only from `evals/results/` and `loadtest/results/`. Never tune the guard against `evals/cache/holdout.jsonl`; new adversarial pairs go into the dev set only.
- Keep CodeQL job names `Analyze (java-kotlin)` and `Analyze (javascript-typescript)`: branch protection requires them.

## Status (Dec 2026)

- Merged: backend + dashboard + PaySetu chatbot, UI overhaul (PR #14), backend hardening (PR #15), docs + `learnings/` + deployment runbook + `docs/LOCAL_TESTING.md` (PR #16), Requests page live refresh (PR #17), PaySetu chat kept in `sessionStorage` (PR #18).
- Pre-deploy audit (Dec 2026): cold-start and chatbot fixes merged (PR #19); follow-ups (chatbot per-visitor limit and 12,000-character context cap, stored text capped at 8,000 characters, masked admin email in logs, `audit_events` purge after 180 days, SSE `X-Accel-Buffering`, template files removed) in `fix/post-audit-hardening`. Verify on deploy: startup memory peak within 512 MB, cold-start time on 0.1 CPU, `PRAHARI_TRUSTED_PROXY_HOPS`, SSE through the Vercel rewrite, Neon compute hours (keep keepalive off).
- Before deploying, the user wants a full manual end-to-end pass locally with `docs/LOCAL_TESTING.md` (13 test journeys + checklist).
- **Not deployed yet.** Step-by-step runbook: `docs/DEPLOYMENT.md`. Plan: Neon (Postgres 16, Singapore, direct non-pooled host) → Render Blueprint from `deploy/render.yaml` → Vercel project for `frontend/` → Vercel project for `examples/paysetu-support/` → run `/deploy-check`.
- Backend live (Dec 2026): Neon + Render at `https://prahari-ai-csfx.onrender.com`, Gemini and Groq free-tier keys enabled; `frontend/vercel.json` rewrites point there. First deploy was OOM-killed at startup; fixed by loading ONNX without Spring AI (PR #25).
- Deploy follow-ups: Check `PRAHARI_TRUSTED_PROXY_HOPS` (default 1; may need 2 because dashboard traffic goes Vercel → Render). The chatbot needs a Prahari key created by the admin on the live dashboard. Gemini/Groq keys are optional (simulated providers otherwise).
- After deploy: live links in README, demo video script, resume bullets, LinkedIn post.

## Layout

| Path | What |
|---|---|
| `backend/` | Java 21, Spring Boot 4.2 (MVC + virtual threads, Security, JdbcClient), Postgres 16 + pgvector, Flyway |
| `frontend/` | Dashboard + public pages (landing, live demo, docs, login). React 19, Vite 8, TS 7 strict, Tailwind v4, TanStack Query, Zod, Recharts |
| `examples/paysetu-support/` | Example customer chatbot (fictional company) calling Prahari via the OpenAI SDK; Vercel Function in `api/`, shared logic in `server/` |
| `learnings/` | Newcomer guide: `01-functional-overview`, `02-prerequisites` (concepts + every technology), `03-high-level-design`, `04-low-level-design` |
| `docs/` | `ARCHITECTURE.md` (reference), `adr/` (decisions with dated update notes), `INTERVIEW_GUIDE.md`, `LOCAL_TESTING.md` (step-by-step local runbook), `PLAN.md` (original plan + status note) |
| `evals/` | Cache-safety and PII datasets, generators, result reports |
| `loadtest/` | k6 script and laptop results |
| `deploy/` | docker-compose, Render blueprint, nginx, Prometheus/Grafana |

Backend packages (`backend/src/main/java/ai/prahari/`): `gateway` (pipeline), `provider` (adapters, routing, circuit breakers), `cache` (keys, fingerprint, ContentGuard, pgvector lookup), `pii` (detector, redaction session, streaming restorer), `embedding` (ONNX MiniLM on a platform-thread pool), `budget`, `ratelimit`, `tenancy` (keys, policies, bootstrap), `admin` (dashboard API, auth), `observability` (request log writer, live events, maintenance jobs), `demo`, `common` (properties, errors, `ClientIpResolver`, `SecretsCheck`).

Request pipeline lives in `backend/src/main/java/ai/prahari/gateway/GatewayService.java`. Order matters: auth → validate → rate limit → PII redact → cache → budget reserve → route/fallback → settle → cache store (redacted) → restore → async log.

## Commands

```bash
# database
docker compose -f deploy/docker-compose.yml up -d postgres
# backend (needs scripts/fetch-embedding-model.sh once)
cd backend && set -a && source ../.env && set +a && ./mvnw spring-boot:run
cd backend && ./mvnw -B verify                    # all tests + JaCoCo (Docker must run: Testcontainers)
cd backend && ./mvnw -B -Dtest='GatewayIntegrationTest' test
cd backend && PRAHARI_EVALS=true ./mvnw test -Dtest='*EvalTest' -Dsurefire.failIfNoSpecifiedTests=false
# frontend
cd frontend && npx tsc -p tsconfig.app.json --noEmit && npm run lint && npx vitest run && npm run build
# example chatbot
cd examples/paysetu-support && npx vitest run && npm run build
```

Ports: backend 8080 (metrics on management port 9091), dashboard 5173, chatbot 5174. Full local walkthrough: `docs/LOCAL_TESTING.md`.

Current test baseline: 210 backend (+2 eval suites, skipped unless `PRAHARI_EVALS=true`), 39 frontend, 31 chatbot. Coverage 90.8% core packages (gateway, gateway.web, cache, pii, budget, provider, ratelimit), 87.6% overall; it moves ~0.1–0.2 between runs.

## Conventions

- Backend: Jackson 3 (`tools.jackson.*`). Explicit SQL via `JdbcClient`, no JPA. New schema = new Flyway file `V<n>__name.sql` (V1–V5 exist), never edit applied migrations. `/v1/**` errors use the OpenAI error envelope; `/api/v1/**` uses RFC 9457 ProblemDetail with fixed, safe detail strings. Admin writes need `@PreAuthorize` and CSRF (SPA cookie; login and demo sign-in need CSRF too). Never log prompt text, PII values or upstream bodies.
- Security model: production (`PRAHARI_SECURE_COOKIES=true`) refuses to start with default or weak `PRAHARI_SECURITY_JWT_SECRET` / `PRAHARI_SECURITY_KEY_PEPPER` (`SecretsCheck`). Client IPs come from `ClientIpResolver` (trusted hops from the right of `X-Forwarded-For`), never the leftmost value. Sessions are revocable via `users.token_version`.
- Privacy: only redacted text is stored. ALLOW mode or partial PII policies skip the cache and mask stored log content. Live events carry no prompt/response content.
- Frontend: Zod-parse every API response (`src/lib/schemas.ts`), call the API only through `src/lib/api.ts`, pages lazy-loaded via `src/lazyPages.ts`. Design system lives in `src/index.css` (`@theme` tokens, `animate-in`, `card-hover`, `glass`…) and `src/components/ui/`. Zero lint warnings (oxlint).
- Tests: integration tests extend `integration/IntegrationTestBase` (shared context + pgvector container, shared DB: never assume a clean table). ArchUnit rules in `arch/ArchitectureTest`.
- Commits: Conventional Commits (`feat:`, `fix:`, `test:`, `ci:`, `docs:`, `chore:`), body explains why.
- Writing (docs, UI text): short sentences, active voice, no marketing fluff. When behaviour changes, update `docs/ARCHITECTURE.md`, the relevant ADR (dated update note) and `learnings/` in the same PR.

## Gotchas

- CI's Maven wrapper download sometimes fails transiently: `gh run rerun <id> --failed`.
- A second Vite dev server for the same project needs `--bypass-lock`.
- Request detail accepts both the row UUID and the public `req_…` id.

## Project skills

`/verify` full checks · `/run-local` start the stack · `/ship-pr` branch → PR → checks · `/evals` re-measure and update README numbers · `/deploy-check` smoke-test live URLs.
