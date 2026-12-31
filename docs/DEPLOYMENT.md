# Deploying Prahari AI for free

This runbook deploys the whole system on free tiers:

| Part | Service | Config in the repo |
|---|---|---|
| Database | Neon PostgreSQL (pgvector) | none; Flyway creates the schema on first start |
| Gateway backend | Render web service (Docker) | `deploy/render.yaml`, `backend/Dockerfile` |
| Dashboard and public pages | Vercel project, root `frontend/` | `frontend/vercel.json` |
| PaySetu example chatbot | Vercel project, root `examples/paysetu-support/` | `examples/paysetu-support/vercel.json` |
| Optional keepalive | GitHub Actions | `.github/workflows/keepalive.yml` |

Do the steps in order: each step needs a value from the one before.

Before you start:

- Run the local end-to-end pass in [LOCAL_TESTING.md](LOCAL_TESTING.md).
- Merge the code you want to deploy to `main`. Render and Vercel build from GitHub.
- Never paste secrets into chat, issues or commits. Type them only into the Neon, Render and Vercel dashboards.

## 1. Neon: the database

1. Create a Neon project. Pick PostgreSQL 16 and the AWS Singapore region (`ap-southeast-1`), close to Render's Singapore region.
2. Open the connection details. Choose the **direct** host, not the pooled one (the host name without `-pooler`). Flyway and the Hikari pool work best with a direct connection.
3. Note three values:
   - `SPRING_DATASOURCE_URL` = `jdbc:postgresql://<direct-host>/<database>?sslmode=require`
   - `SPRING_DATASOURCE_USERNAME` = the role name
   - `SPRING_DATASOURCE_PASSWORD` = the role password

You do not need to create tables or the `vector` extension. Migration `V1__baseline.sql` runs `CREATE EXTENSION IF NOT EXISTS vector` and Flyway applies V1 to V9 on the first start.

## 2. Secrets

Generate two different secrets on your machine. Each must be at least 32 bytes.

```bash
openssl rand -base64 48   # PRAHARI_SECURITY_KEY_PEPPER
openssl rand -base64 48   # PRAHARI_SECURITY_JWT_SECRET
```

Also choose the owner login: `PRAHARI_ADMIN_EMAIL` and `PRAHARI_ADMIN_PASSWORD` (12 to 72 characters).

Rules:

- With `PRAHARI_SECURE_COOKIES=true` (set by the blueprint), `SecretsCheck` stops the app if a secret is missing, shorter than 32 bytes, a published default, contains `change-me`, or if the pepper equals the JWT secret.
- Changing the pepper later makes every existing API key invalid. Changing the JWT secret signs every user out. Store both in a password manager.

## 3. Render: the backend

1. In Render, choose **New > Blueprint** and connect the `dev-jeeva1225/prahari-ai` repository. Render reads `deploy/render.yaml` and creates the `prahari-ai` web service (free plan, Singapore, Docker, root `backend`).
2. Fill in the `sync: false` variables when Render asks:

   | Variable | Value |
   |---|---|
   | `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | from step 1 |
   | `PRAHARI_SECURITY_KEY_PEPPER` / `PRAHARI_SECURITY_JWT_SECRET` | from step 2 |
   | `PRAHARI_ADMIN_EMAIL` / `PRAHARI_ADMIN_PASSWORD` | from step 2 |
   | `GEMINI_API_KEY` / `GROQ_API_KEY` | optional free-tier keys ([Google AI Studio](https://aistudio.google.com/apikey), [Groq console](https://console.groq.com/keys)); leave empty to use only the simulated providers |
   | `GEMINI_ENABLED` / `GROQ_ENABLED` | `true` for each provider whose key you set, otherwise `false` |

   The blueprint already sets `PRAHARI_SECURE_COOKIES=true`, `LOG_FORMAT=ecs` and `DB_POOL_SIZE=5`. The two `*_ENABLED` switches are `sync: false`, so they live only in the Render dashboard and a later Blueprint sync never turns a provider off.

   With both keys, `prahari/smart` (used by PaySetu and the playground) tries Groq, then Gemini. The simulated provider is used only when no real provider is configured, so with a single key there is no backup. When a free tier hits its rate limit (429), the next provider answers in the same request, and the circuit breaker skips a provider that keeps failing. The public demo scenarios always use the simulated providers, so free-tier limits never affect them.
3. Decide on the settings the blueprint does not set:
   - **`SPRINGDOC_ENABLED`** (default `true`). When on, Swagger UI (`/api/v1/docs`) and the OpenAPI spec (`/api/v1/openapi`) are public. That is useful for a portfolio demo: reviewers can browse the API. It also describes every endpoint to anyone. Every endpoint still needs its own authentication, so this is not a hole, but set `false` if you prefer a smaller surface.
   - **`PRAHARI_TRUSTED_PROXY_HOPS`** (default `1`). Start with `1` and set it from evidence in step 7. The live deployment uses `4`.
   - **`PRAHARI_PII_NAMES_ENABLED`** (default `false`). `true` loads the person-name model so policies can mask names ([ADR-0015](adr/0015-opt-in-person-name-detection.md)). On the free plan it raises peak memory from about 366 MB to about 479 MB of the 512 MB limit and adds about 0.4 s per short message (up to 0.9 s measured) to requests whose policy masks names. The model loads in about 40 s after each start; until then those requests get `503 pii_detector_unavailable`. The live deployment leaves it off.
   - **`PRAHARI_DEMO_ENABLED`** (default `true`). Anyone can then open the dashboard as a read-only viewer and run the demo. Set `false` for a private installation: the demo sign-in and scenarios stop, open demo sessions end, and the Playground works only for signed-in users.
4. Wait for the first build. The Docker build downloads the embedding model and verifies its SHA-256, so it takes several minutes.
5. Check the logs for:
   - Flyway applying migrations V1 to V9.
   - `Semantic cache embeddings: local ONNX all-MiniLM-L6-v2`. If you see `falling back to hashing embeddings` instead, the model did not load; the app still runs, but semantic hits are lexical only.
   - No `Refusing to start with weak secrets` error.
6. Note the service URL. `frontend/vercel.json` sends both rewrites to the live host, `https://prahari-ai-csfx.onrender.com`. If your URL differs, change both rewrite destinations to your host and merge that change through a pull request before step 4.
7. Test: `curl -s --max-time 90 https://<backend>/livez` and `curl -s https://<backend>/readyz` both return `{"status":"UP"}`.

Render's health check uses `/livez`, not `/readyz`. A short Neon outage then makes the app not-ready without Render restarting it (a restart would reload the ONNX model).

## 4. Vercel: the dashboard

1. In Vercel, import the repository as a new project. Set the **Root Directory** to `frontend`. Vercel reads `frontend/vercel.json` (Vite, `npm run build`, output `dist`).
2. No environment variables are needed. The rewrites send `/api/*` and `/v1/*` to Render, so the browser sees one origin. Cookies stay first-party and `SameSite=Strict` works.
3. Deploy, then open `https://<dashboard>/`. The first API call can take about a minute while Render wakes up; the UI shows a "waking up" banner.
4. Sign in with the admin email and password from step 2. Run the three demo scenarios on the live demo page.

## 5. Vercel: the PaySetu chatbot

1. On the live dashboard, signed in as the owner, open **API keys & budgets** and create a key for the chatbot. Give it a small daily budget. Copy the key once; it is not shown again.
2. Import the repository again as a second Vercel project. Set the **Root Directory** to `examples/paysetu-support`.
3. Set the environment variables:

   | Variable | Value |
   |---|---|
   | `PRAHARI_BASE_URL` | `https://<backend>/v1` (the Render URL, or the dashboard URL plus `/v1`) |
   | `PRAHARI_API_KEY` | the key from step 1 |
   | `PRAHARI_MODEL` | `prahari/smart` |
   | `PRAHARI_DASHBOARD_URL` | `https://<dashboard>` (optional; used for links in the side panel) |

4. Deploy. Ask "How do I reset my UPI PIN?", click **New chat**, and ask it again: the second answer is an exact cache hit.

The key lives only in the Vercel Function (`api/chat.ts`). The browser never sees it.

## 6. Optional: keepalive

Render's free plan sleeps after 15 minutes without traffic. `.github/workflows/keepalive.yml` pings `/livez` every 10 minutes, but only when the repository variable `BACKEND_URL` is set (GitHub > Settings > Secrets and variables > Actions > Variables), for example `https://<backend>`.

Read Render's current free-tier terms before you enable it. A sleeping backend is acceptable for a demo: the UI explains the wait. Leave `BACKEND_URL` unset if in doubt. The keepalive also uses free instance hours, and Neon compute hours when the app touches the database.

## 7. Check the deployment

Run the `/deploy-check` project skill (`.claude/skills/deploy-check/SKILL.md`). It checks only public endpoints: wake-up, readiness, rewrites, demo scenarios, security headers, private metrics, the demo sign-in with CSRF through the Vercel origin, the SSE live feed through the rewrite, Swagger exposure, the trusted-proxy hops, and the chatbot.

### Trusted-proxy hops

`ClientIpResolver` takes the client IP from `X-Forwarded-For`, counting `PRAHARI_TRUSTED_PROXY_HOPS` entries from the right. Dashboard calls go browser → Vercel → Render, and Render sits behind Cloudflare. Calls that go straight to the Render URL skip Vercel and carry one entry fewer.

If the value is too low, the resolver picks a proxy address, and every visitor shares one per-IP bucket (demo: 6 scenario runs per minute; login: 10 attempts per minute). If it is too high, a client can spoof its IP with a fake left-hand entry.

If proxies in the chain use a pool of addresses, a value that points at a proxy changes on every request instead: each request gets a fresh bucket and the per-IP limit never triggers. On the first deploy (Dec 2026), hops `2` picked Cloudflare addresses (`172.69.x.x`, Render's edge), so a burst of 10 demo runs was never limited. The network check showed four entries through the Vercel rewrite (`client, Vercel, Cloudflare, Render`), so the value is `4`; with it, a burst of 10 runs gave 6 allowed and 4 refused.

Set the value from evidence:

1. Sign in to the live dashboard as the admin.
2. In the same browser, open `https://<dashboard>/api/v1/network-check` (through the Vercel rewrite, the path visitors use). It is admin-only and echoes only your own request: the `X-Forwarded-For` chain, other forwarding headers, the TCP peer, and the IP the resolver picks with the current hops.
3. Find your own public IP in the `X-Forwarded-For` chain and count its position from the right: that number is the hops value. Set it on Render and check that `resolvedClientIp` is now your IP.

Then confirm it as `/deploy-check` describes: hit the per-IP limit from one network, then run once from another network in the same minute; only the first network should be limited.

### Manual checklist

- [ ] `/livez` and `/readyz` return `UP`
- [ ] The dashboard loads; the live demo's cache scenario shows miss, exact, semantic, miss, guard_blocked
- [ ] The PII scenario masks Aadhaar, PAN, phone and UPI ID; the outage scenario opens the circuit
- [ ] Owner login works; Keys, Policies, Requests and the live feed load
- [ ] **Continue as demo viewer (read-only)** on the sign-in page opens the dashboard; the create, edit, rotate, revoke and purge buttons are hidden
- [ ] The Render log shows `Ask Prahari: ... documentation chunks searchable by meaning` about 11 minutes after the first deploy, measured at 0.1 CPU (search works by keywords meanwhile; later deploys reuse the stored vectors and finish in seconds); Juno (**Ask Juno about Prahari** in the header of a public page) gives a written answer with citations
- [ ] Optional: measure written answers on the held-out questions with `python3 evals/ask/run_answers.py --set holdout --base https://<render-url>` (about 7 minutes, uses about 36 model calls)
- [ ] `https://<backend>/actuator/prometheus` is not reachable (metrics stay on port 9091)
- [ ] Response headers include `content-security-policy`, `strict-transport-security` and `x-content-type-options`
- [ ] The chatbot answers, the same question in a new chat is a cache hit, and its requests appear in the dashboard
- [ ] Swagger exposure matches your `SPRINGDOC_ENABLED` choice
- [ ] Per-IP limits are per visitor (trusted hops checked)

After the checks pass, add the live links to the README "Try it live" table.

## Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| Render build fails at the model download | GitHub media URL slow or checksum mismatch | Re-deploy; if the checksum fails again, check `MODEL_SHA256` in `backend/Dockerfile` |
| App exits with `Refusing to start with weak secrets` | Missing, short, default or reused secret | Fix the variable in Render (step 2 rules) |
| Logs show connection errors to Neon | Wrong URL, pooled host, or missing `sslmode=require` | Use the direct host and the URL format from step 1 |
| `/readyz` is `DOWN` but `/livez` is `UP` | Neon is unreachable or waking up | Wait a few seconds; check Neon's status and compute limits |
| Dashboard API calls return 404 or HTML | Rewrite host in `frontend/vercel.json` does not match the Render URL | Update the host and redeploy |
| Login returns 403 | CSRF token missing | The SPA handles it; scripts must call `GET /api/v1/auth/csrf` first and send `X-XSRF-TOKEN` |
| Login works but the next call returns 401 | Cookies not sent; the dashboard is not using the same-origin rewrite | Call `/api/v1` through the Vercel domain, not the Render domain |
| Live feed never updates | The SSE stream is buffered or cut | Check with `curl -N` through the dashboard origin (`/deploy-check` step 7) |
| Every visitor gets 429 together | `PRAHARI_TRUSTED_PROXY_HOPS` points at a fixed proxy address | Check `/api/v1/network-check` as the admin and set the hops from it |
| The per-IP demo limit never triggers | `PRAHARI_TRUSTED_PROXY_HOPS` points at a proxy pool (for example Cloudflare `172.64.0.0/13`) | Same: set the hops from `/api/v1/network-check` |
| Chatbot returns an auth error | Wrong or revoked `PRAHARI_API_KEY`, or `PRAHARI_BASE_URL` without `/v1` | Create a new key and check the URL |
| Real-provider answers never appear | `*_ENABLED` still `false`, empty key, or the playground's real-call bucket is empty | Set both variables; the bucket refills over 24 hours |
| First request takes about a minute | Render free instance was asleep | Expected; optionally enable keepalive (step 6) |
