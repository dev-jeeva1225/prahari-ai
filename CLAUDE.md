# Prahari AI

OpenAI-compatible LLM gateway: PII redaction (Indian IDs, bank accounts, addresses, per-policy deny-lists, opt-in secrets and person names), exact + entity-guarded semantic cache, budgets, rate limits, provider failover, React dashboard, and Ask Prahari (a docs assistant that calls its model through the gateway). Portfolio project of Jeevan Allu, built to run at zero cost.

New to the repo? Read `learnings/README.md` first: the functional overview, prerequisites, HLD and LLD written for newcomers. `docs/ARCHITECTURE.md` is the precise reference.

## Hard rules

- **Identity:** strictly use `Jeevan Allu <allujeevan1225@gmail.com>` for every commit (set in repo-local git config) and the GitHub user `dev-jeeva1225` for every `gh` command and push (`gh auth switch --user dev-jeeva1225`).
- **`main` is protected:** changes go through a pull request (squash merge, required checks). Never push to `main`. Ask the user before pushing a branch or opening a PR. Never merge PRs; the user merges.
- **PR descriptions:** never add a "Generated with Claude Code" line. Commits keep the `Co-Authored-By` trailer.
- **Secrets:** never read, print or commit `.env`, `.env.local` or API keys. The user types keys into `.env` / Render / Vercel. Never ask for a key in chat.
- **Data:** synthetic data only. Valid-looking Aadhaar numbers must be generated with `Checksums.verhoeffCheckDigit`; never use real personal data.
- **Honest numbers:** README "Measured results" come only from `evals/results/` and `loadtest/results/`. Never tune the guard against `evals/cache/holdout.jsonl`, PII detectors against `evals/pii/holdout.jsonl`, `evals/pii/names/holdout.jsonl` or `evals/pii/secrets/holdout.jsonl`, or Ask Prahari's search, prompt or threshold against `evals/ask/holdout.jsonl`; new adversarial cases go into the dev sets only.
- Keep CodeQL job names `Analyze (java-kotlin)` and `Analyze (javascript-typescript)`: branch protection requires them.

## Status (Dec 2026)

- Merged: backend + dashboard + PaySetu chatbot, UI overhaul (PR #14), backend hardening (PR #15), docs + `learnings/` + deployment runbook + `docs/LOCAL_TESTING.md` (PR #16), Requests page live refresh (PR #17), PaySetu chat kept in `sessionStorage` (PR #18), demo walkthrough (PR #22), PaySetu UX: chats sidebar and Prahari panel tabs (PR #27), dashboard sign-in entry and viewer-to-admin switch (PR #28).
- Post-deploy (Dec 2026): masking proof with `x-prahari-show-redacted` (PR #32), `docs/QUESTIONNAIRE.md` (PR #33), bank accounts, addresses and per-policy deny-lists (PR #34, ADR-0013), Ask Prahari docs assistant and its panel (named Juno on the site since Dec 22; Ask Prahari in code and docs) (PRs #35, #36, ADR-0014), Groq before Gemini in `prahari/smart` (PR #38), opt-in person-name detection (PR #39, ADR-0015; off on Render). Output guard: per-policy banned phrases in answers, masked or replaced (ADR-0016, V8).
- Pre-deploy audit (Dec 2026): cold-start and chatbot fixes merged (PR #19); follow-ups (chatbot per-visitor limit and 12,000-character context cap, stored text capped at 8,000 characters, masked admin email in logs, `audit_events` purge after 180 days, SSE `X-Accel-Buffering`, template files removed) merged in PR #20. Still to watch live: Neon compute hours (keep keepalive off).
- **Deployed (Dec 2026).** Dashboard and public pages: `https://prahari-ai-sigma.vercel.app` (Vercel, root `frontend/`). PaySetu chatbot: `https://paysetu-support.vercel.app` (Vercel, root `examples/paysetu-support/`, key `paysetu-bot`). Backend: `https://prahari-ai-csfx.onrender.com` (Render free) on Neon. Runbook: `docs/DEPLOYMENT.md`.
- Deploy notes: first deploy was OOM-killed at startup; fixed by loading ONNX without Spring AI (PR #25). `PRAHARI_TRUSTED_PROXY_HOPS=4` on Render: through the Vercel rewrite `X-Forwarded-For` is `client, Vercel, Cloudflare, Render`, found with the admin-only `/api/v1/network-check` (PR #29); verified 6 of 10 burst demo runs allowed. Direct calls to the Render URL have one entry fewer and can spoof past the per-IP demo limit (global limit still applies). Gemini and Groq free-tier keys enabled.
- Late Dec 2026: output guard (PR #54), assistant named Juno (PR #57), redesigned public pages and dashboard (PR #58), `?next=` sign-in redirect (PR #67), show-password button (PR #69), 6-minute product tour video (PR #70), user guide at `/guide` with a PDF (PR #71), reserved built-in key names and a complete demo switch (PR #72).
- Data-leakage challenge feedback (Dec 28, 2026; deadline Jan 4, 2027): opt-in `SECRET` type and `benchmark/` (masking without the server, harness adapter, Docker image), ADR-0017. `RULE_BASED` is now `PiiType.STANDARD`.
- Next: resume bullets, LinkedIn launch. Features are frozen unless an interviewer or client asks. Live links are in the README and the portfolio site.

## Layout

| Path | What |
|---|---|
| `backend/` | Java 21, Spring Boot 4.2 (MVC + virtual threads, Security, JdbcClient), Postgres 16 + pgvector, Flyway |
| `frontend/` | Dashboard + public pages (landing, live demo, user guide, docs, login). React 19, Vite 8, TS 7 strict, Tailwind v4, TanStack Query, Zod, Recharts |
| `examples/paysetu-support/` | Example customer chatbot (fictional company) calling Prahari via the OpenAI SDK; Vercel Function in `api/`, shared logic in `server/` |
| `learnings/` | Newcomer guide: `01-functional-overview`, `02-prerequisites` (concepts + every technology), `03-high-level-design`, `04-low-level-design` |
| `docs/` | `ARCHITECTURE.md` (reference), `adr/` (decisions with dated update notes), `QUESTIONNAIRE.md` (common questions and answers), `LOCAL_TESTING.md` (step-by-step local runbook), `PLAN.md` (original plan + status note) |
| `evals/` | Cache-safety, PII and Ask Prahari datasets, generators, result reports |
| `benchmark/` | Masking without the server (`mask`), Drawerrr harness adapter, Docker image, public result |
| `loadtest/` | k6 script and laptop results |
| `deploy/` | docker-compose, Render blueprint, nginx, Prometheus/Grafana |

Backend packages (`backend/src/main/java/ai/prahari/`): `gateway` (pipeline), `provider` (adapters, routing, circuit breakers), `cache` (keys, fingerprint, ContentGuard, pgvector lookup), `guard` (output guard: banned answer phrases, MASK or REPLACE, streaming hold-back), `pii` (detector registry: regex, address, deny-list and opt-in name detectors; distilbert-NER model behind `LoadingNameFinder`, fail closed with 503; redaction session, streaming restorer), `embedding` (ONNX MiniLM on a platform-thread pool), `budget`, `ratelimit`, `tenancy` (keys, policies, bootstrap), `admin` (dashboard API, auth), `observability` (request log writer, live events, maintenance jobs), `demo`, `ask` (Ask Prahari: Lucene BM25 + MiniLM hybrid docs search, cited answers through the gateway as the `docs-bot` key), `common` (properties, errors, `ClientIpResolver`, `SecretsCheck`, `NativeCallPool` for ONNX calls, `NameDetectionConfig`).

Request pipeline lives in `backend/src/main/java/ai/prahari/gateway/GatewayService.java`. Order matters: auth → validate → rate limit → PII redact → cache → budget reserve → route/fallback → settle → cache store (redacted) → output guard → restore → async log.

## Commands

```bash
# database
docker compose -f deploy/docker-compose.yml up -d postgres
# backend (needs scripts/fetch-embedding-model.sh once; scripts/fetch-name-model.sh for names and OnnxNameModelTest)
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

Current test baseline: 761 backend runs (300 are randomised repeats of the streaming output-guard tests; +5 eval suites, skipped unless `PRAHARI_EVALS=true`), 79 frontend, 38 chatbot. Coverage 92.8% core packages (gateway, gateway.web, cache, pii, budget, provider, ratelimit), 90.6% overall; it moves ~0.1–0.2 between runs.

## Conventions

- Backend: Jackson 3 (`tools.jackson.*`). Explicit SQL via `JdbcClient`, no JPA. New schema = new Flyway file `V<n>__name.sql` (V1–V8 exist), never edit applied migrations. `/v1/**` errors use the OpenAI error envelope; `/api/v1/**` uses RFC 9457 ProblemDetail with fixed, safe detail strings. Admin writes need `@PreAuthorize` and CSRF (SPA cookie; login and demo sign-in need CSRF too). Never log prompt text, PII values or upstream bodies.
- Security model: production (`PRAHARI_SECURE_COOKIES=true`) refuses to start with default or weak `PRAHARI_SECURITY_JWT_SECRET` / `PRAHARI_SECURITY_KEY_PEPPER` (`SecretsCheck`). Client IPs come from `ClientIpResolver` (trusted hops from the right of `X-Forwarded-For`), never the leftmost value. Sessions are revocable via `users.token_version`.
- Privacy: only redacted text is stored. ALLOW mode or partial PII policies skip the cache and mask stored log content. Live events carry no prompt/response content.
- Frontend: Zod-parse every API response (`src/lib/schemas.ts`), call the API only through `src/lib/api.ts`, pages lazy-loaded via `src/lazyPages.ts`. Design system lives in `src/index.css` (`@theme` tokens, `.dark` / `.on-paper` token overrides, `animate-in`, `card-hover`, `glass`, scroll-reveal and view-transition rules…) and `src/components/ui/`; scroll motion (`Reveal`, `SplitWords`, `CountUp`) in `src/components/motion/`. Zero lint warnings (oxlint).
- Tests: integration tests extend `integration/IntegrationTestBase` (shared context + pgvector container, shared DB: never assume a clean table). ArchUnit rules in `arch/ArchitectureTest`.
- Commits: Conventional Commits (`feat:`, `fix:`, `test:`, `ci:`, `docs:`, `chore:`), body explains why.
- Writing (docs, UI text): short sentences, active voice, no marketing fluff. When behaviour changes, update `docs/ARCHITECTURE.md`, the relevant ADR (dated update note) and `learnings/` in the same PR.

## Gotchas

- Docs edits: run `python3 scripts/build-docs-bundle.py` and commit `backend/src/main/resources/ask/docs-chunks.jsonl`; CI fails on a stale bundle.
- User guide: one source, `frontend/src/content/user-guide.md`, shown at `/guide`, printed to `frontend/public/prahari-ai-user-guide.pdf` and searched by Ask Prahari. After an edit run `scripts/build-user-guide-pdf.sh` and `scripts/build-docs-bundle.py`, and commit both outputs. Update the guide when a screen, setting, limit or error changes.
- CI's Maven wrapper download sometimes fails transiently: `gh run rerun <id> --failed`.
- A second Vite dev server for the same project needs `--bypass-lock`.
- Request detail accepts both the row UUID and the public `req_…` id.

## Project skills

`/verify` full checks · `/run-local` start the stack · `/ship-pr` branch → PR → checks · `/evals` re-measure and update README numbers · `/deploy-check` smoke-test live URLs.
