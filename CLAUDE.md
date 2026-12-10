# Prahari AI

OpenAI-compatible LLM gateway: Indian PII redaction, exact + entity-guarded semantic cache, budgets, rate limits, provider failover, React dashboard. Portfolio project of Jeevan Allu, built to run at zero cost.

## Hard rules

- **Identity:** strictly use `Jeevan Allu <allujeevan1225@gmail.com>` for every commit (set in repo-local git config) and the GitHub user `dev-jeeva1225` for every `gh` command and push (`gh auth switch --user dev-jeeva1225`).
- **`main` is protected:** changes go through a pull request (squash merge, required checks). Never push to `main`. Ask the user before pushing a branch or opening a PR. Never merge PRs; the user merges.
- **Secrets:** never read, print or commit `.env`, `.env.local` or API keys. The user types keys into `.env` / Render / Vercel. Never ask for a key in chat.
- **Data:** synthetic data only. Valid-looking Aadhaar numbers must be generated with `Checksums.verhoeffCheckDigit`; never use real personal data.
- **Honest numbers:** README "Measured results" come only from `evals/results/` and `loadtest/results/`. Do not tune the guard against `evals/cache/holdout.jsonl`.
- Keep CodeQL job names `Analyze (java-kotlin)` and `Analyze (javascript-typescript)`: branch protection requires them.

## Layout

| Path | What |
|---|---|
| `backend/` | Java 21, Spring Boot 4.2 (MVC + virtual threads, Security, JdbcClient), Postgres 16 + pgvector, Flyway |
| `frontend/` | Dashboard + public demo. React 19, Vite 8, TS 7 strict, Tailwind v4, TanStack Query, Zod, Recharts |
| `examples/paysetu-support/` | Example customer chatbot (fictional company) calling Prahari via the OpenAI SDK; Vercel Function in `api/` |
| `evals/` | Cache-safety and PII datasets, generators, result reports |
| `loadtest/` | k6 script and laptop results |
| `deploy/` | docker-compose, Render blueprint, nginx, Prometheus/Grafana |
| `docs/` | `PLAN.md`, `ARCHITECTURE.md`, `adr/`, `INTERVIEW_GUIDE.md` |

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

Ports: backend 8080 (metrics on management port 9091), dashboard 5173, chatbot 5174.

## Conventions

- Backend: Jackson 3 (`tools.jackson.*`). Explicit SQL via `JdbcClient`, no JPA. New schema = new Flyway file `V<n>__name.sql`, never edit applied migrations. `/v1/**` errors use the OpenAI error envelope; `/api/v1/**` uses RFC 9457 ProblemDetail. Admin writes need `@PreAuthorize` and CSRF (SPA cookie). Never log prompt text or PII values.
- Frontend: Zod-parse every API response (`src/lib/schemas.ts`), call the API only through `src/lib/api.ts`, pages lazy-loaded via `src/lazyPages.ts`. Zero lint warnings.
- Tests: integration tests extend `integration/IntegrationTestBase` (shared context + pgvector container). ArchUnit rules in `arch/ArchitectureTest`.
- Commits: Conventional Commits (`feat:`, `fix:`, `test:`, `ci:`, `docs:`, `chore:`), body explains why.
- Writing (docs, UI text): short sentences, active voice, no marketing fluff.

## Project skills

`/verify` full checks · `/run-local` start the stack · `/ship-pr` branch → PR → checks · `/evals` re-measure and update README numbers · `/deploy-check` smoke-test live URLs.
