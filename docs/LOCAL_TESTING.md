# Run and test Prahari AI locally, end to end

A hands-on runbook. You start every part of the system on one laptop, then walk through every use case the way a real user, customer and admin would, with the exact expected result for each step. Tick the checklist at the end as you go.

- First time: about 60–75 minutes (setup 15, tests 45–60).
- Later runs: start from [Part B](#part-b-start-everything).
- Not deployed anywhere: everything here runs on `localhost`.

## What runs locally

| Part | URL | Role |
|---|---|---|
| Postgres 16 + pgvector | `localhost:5432` (Docker) | All data: keys, policies, budgets, rate-limit buckets, cache vectors, request logs |
| Prahari backend | http://localhost:8080 | The gateway (`/v1/**`) and the dashboard API (`/api/v1/**`) |
| Backend metrics | http://localhost:9091/actuator/prometheus | Internal management port, never exposed publicly |
| Prahari dashboard | http://localhost:5173 | Landing page, public live demo, user guide, docs, admin dashboard |
| PaySetu chatbot | http://localhost:5174 | Example customer app (a fictional payments company) that calls the gateway |

Answers come from the built-in **simulated AI providers** unless Gemini or Groq keys are configured. Everything else is real: masking, cache, guard, budgets, rate limits, failover, logging and the dashboard.

**Use made-up data only.** The sample Aadhaar `2345 6789 0124` and PAN `ABCPE1234F` below are synthetic.

---

## Part A: One-time setup

**A1. Check the tools.** Each command must work:

```bash
docker --version   # Docker Desktop installed and running (whale icon in the menu bar)
java -version      # must say 21
node -v            # 22 or newer (Vite 8 needs ^20.19 or >=22.12)
git --version
```

**A2. Get the latest code:**

```bash
cd prahari-ai
git switch main && git pull --ff-only
```

**A3. Create the backend settings file** (skip if `.env` already exists):

```bash
cp .env.example .env
```

Open `.env` in an editor and set:

```
PRAHARI_ADMIN_EMAIL=admin@prahari.local
PRAHARI_ADMIN_PASSWORD=Admin-Pass-2026
```

- The password needs 12 to 72 characters. These two values are your dashboard login.
- Leave the `change-me` secrets as they are for local runs. The backend logs a warning about development secrets; that is expected locally. In production it refuses to start with them.
- `.env` is git-ignored. Never commit it or paste it anywhere.

**A4. Download the embedding model** (about 90 MB, once):

```bash
./scripts/fetch-embedding-model.sh
```

Optional, only to try person-name masking: run `./scripts/fetch-name-model.sh` (about 66 MB,
three checksums) and add `PRAHARI_PII_NAMES_ENABLED=true` to `.env`. A few seconds after
start-up the backend logs `Name detection: distilbert-NER ready`, and the Policies page lets
you tick **Person names**.

**A5. Install the frontend packages** (once, and again after `package.json` changes):

```bash
(cd frontend && npm install)
(cd examples/paysetu-support && npm install)
```

---

## Part B: Start everything

Use four terminal tabs, all starting in the `prahari-ai` folder.

**B1. Tab 1: database, and free the ports**

```bash
docker compose -f deploy/docker-compose.yml up -d postgres
lsof -ti:8080,5173,5174 | xargs kill 2>/dev/null; echo ports-free
```

**B2. Tab 1: backend**

```bash
cd backend
set -a; source ../.env; set +a
./mvnw spring-boot:run
```

Wait for `Started PrahariGatewayApplication`. Keep the tab open. On a new database, Flyway applies migrations V1 to V9 first. On an older database it applies only the missing ones; your data is kept.

Look for these log lines:

| Log line | Meaning |
|---|---|
| `Development secrets in use` (WARN) | Expected locally |
| `local ONNX all-MiniLM-L6-v2` | Semantic cache uses the real model. Good |
| `falling back to hashing embeddings` (WARN) | Model files missing: run A4 and restart. The backend still works, but the semantic cache is much weaker |

**B3. Tab 2: dashboard**

```bash
cd frontend && npm run dev
```

**B4. Tab 3: chatbot.** Start it in Test 5; it needs an API key first.

**B5. Tab 4: smoke checks**

```bash
curl -s localhost:8080/livez          # {"status":"UP"}  the process is alive
curl -s localhost:8080/readyz         # {"status":"UP"}  alive and the database answers
curl -s localhost:9091/actuator/prometheus | grep -c '^prahari_'   # a number > 0: metrics work
```

Open http://localhost:8080/api/v1/docs: Swagger UI lists the dashboard API.

---

## Part C: End-to-end test journeys

The journeys build on each other, so run them in order. Each step gives **Do** and **Expected**.

### Test 1: Public website (visitor)

| # | Do | Expected |
|---|---|---|
| 1 | Open http://localhost:5173 | Landing page: the headline next to a deck of three inspection slips (a refused cache match, a masked Aadhaar number, a rerouted outage; wide screens only), measured results, the 6-minute video tour with chapters, one request passing eight gates as you scroll, code tabs, guardrail tiles, and links that open the live demo |
| 2 | Hover cards and buttons | Cards lift; button arrows nudge right |
| 3 | Code block: switch Python / Node.js / curl, click **Copy** | Tabs switch; "Copied" feedback; long lines scroll sideways instead of being cut off |
| 4 | Click the theme toggle (sun/moon) | Whole site switches between light and dark; reload keeps your choice |
| 5 | Click **Docs** | Sticky "On this page" sidebar highlights the section you read; quickstart, headers table, errors table (400, 401, 403, 404, 413, 429, 502, 503) |
| 6 | Open http://localhost:5173/does-not-exist | Friendly 404 page with links home |
| 7 | Narrow the window to phone width (or browser dev tools, 390 px) | Nothing overflows; header stays on one line |

### Test 2: Public live demo (no login)

Open http://localhost:5173/demo. Pick each scenario tile. Before you run it, the page lists what each step will do. Click **Run scenario**: each row turns into its measured result one at a time (**Show all steps** skips the replay), then a **What this run proved** summary appears with a link to the same requests in the dashboard.

| Scenario | Expected |
|---|---|
| **Cache that knows ₹500 from ₹5000** | Sent to the AI provider → Answered from the cache: identical question → same meaning (about 99% similar) → Sent to the AI provider → **Cache refused: ₹500 ≠ ₹5000**, with the cached and new sentences side by side and the amounts highlighted. Each row shows its route (cache, provider), latency and cost |
| **Personal data never leaves** | Four steps: the customer's message with the real values highlighted; what leaves the gateway (`[AADHAAR_1]`, `[PAN_1]`, `[PHONE_1]`, `[UPI_1]`) with a placeholder-to-value table; the AI's answer with placeholders; what the customer receives with the real values restored |
| **Survive a provider outage** | Requests 1–4: "Primary provider down: backup answered". Request 5: the circuit breaker opens; the circuit meter turns red at 5 of 5 failures. Request 6: "Circuit open: primary skipped, backup answered" |

Then click **Run again** (or **Run it again** in the summary) about 7 times within a minute, using **Show all steps** to skip each replay: the demo shows "Too many demo runs right now. Try again in Ns." (per-visitor limit: 6 scenario runs per minute). Wait a minute before continuing.

### Test 3: Sign-in and access control

| # | Do | Expected |
|---|---|---|
| 1 | Open http://localhost:5173 (the header shows **Sign in**), click **Sign in**, then **Continue as demo viewer (read-only)**. Back on a public page, the header now shows **Dashboard** | Dashboard opens; amber "Read-only demo" banner; Overview shows the demo traffic from Test 2 |
| 2 | Visit **Keys** and **Policies** | Everything is visible, but create, edit, rotate, revoke and purge actions are hidden |
| 3 | On **Requests**, click **Sign in as admin** (sidebar card) or **Sign in** in the amber banner | The demo session ends and /login opens; after an admin sign-in you return to **Requests**. Go back to /login for the next steps (sign out from the sidebar icon if you signed in) |
| 4 | On /login, enter the admin email with a wrong password, **six times** | Attempts 1–5: "Invalid email or password." Attempt 6: "Too many sign-in attempts. Wait a minute and try again." The limit is per account, so changing networks does not help an attacker |
| 5 | Wait one minute, then sign in with the real admin email and password | You land on **Overview** with full rights (no read-only banner) |

### Test 4: Create an API key

1. Sidebar **API keys & budgets** → **Create key**.
2. Name `paysetu-bot`, policy `default`, daily limit `20`, monthly limit `200`, then create.
3. A dialog shows the full `pk_live_...` key **once**. Click the copy button, then **I have saved it**.
4. Expected: a toast confirms the key; the new key row shows its prefix, a green status dot and empty **Today** / **This month** budget bars. Reloading never shows the full key again.

### Test 5: The PaySetu chatbot, as a customer

Start the chatbot in Tab 3:

```bash
cd examples/paysetu-support
cp .env.example .env.local
```

Paste the key after `PRAHARI_API_KEY=` in `.env.local`, save, then:

```bash
npm run dev
```

Open http://localhost:5174 and keep **What Prahari did** visible. Prahari caches whole conversations, so a repeat only matches in a fresh chat: click **New chat** between steps when told to. The demo chips above the message box ("Try in a new chat") do this for you. **New chat** clears both the conversation and the panel. Each answer has a `#n` chip; clicking it opens that answer in the panel. The panel's **This answer** tab shows one answer at a time (**Older** / **Newer** to step through), and **All answers** lists the whole chat on one line per answer. The **Chats** sidebar on the left (the ☰ menu on smaller screens) lists the last 10 previous chats of this tab; opening one swaps it with the open chat.

| # | Do | Expected in the reply and the side panel |
|---|---|---|
| a | Click the **Common question** card ("How do I reset my UPI PIN?") | A helpful answer; tag **New question**; latency of several hundred ms; a small ₹ cost |
| b | **New chat**, same question again | **Answered from cache**, about 10–30 ms, ₹0 |
| c | **New chat**, **Same meaning** ("What are the steps to reset my UPI PIN?") | **Answered from cache (same meaning)** with a similarity score such as 0.96 |
| d | **New chat**, **Personal details** | Panel: **Masked Aadhaar** and PAN (shield step). The reply shows *your* real values: Prahari restored them after the AI saw only placeholders |
| e | **New chat**, **Amount ₹500**. Then **New chat**, **Amount ₹5,000** | The ₹5,000 answer is **Cache refused: details differ**, with a very high similarity (about 0.99): same wording, different amount, so the cached answer is not reused |
| f | Ask a follow-up in the same chat | The conversation continues with context |
| g | Click **Open in Prahari dashboard** on any message | The dashboard opens that exact request (signs you in first if needed) |
| h | Toggle the chatbot's theme; narrow the window to phone width | Dark mode works; on mobile the panel opens as a sheet from the bottom |
| i | Refresh the page (⌘R) | The chat and the side panel are still there. Close the tab and open the chatbot again: the chat is gone (it lives in `sessionStorage`) |

The panel counters (**Answers**, **From cache**, **Masked**, **AI cost**) rise as you chat.

### Test 6: Watch it all in the dashboard (admin)

| # | Do | Expected |
|---|---|---|
| 1 | Put the dashboard **Overview** next to the chatbot; send a chatbot message | The **Live** feed shows the request within a second, with its cache badge; stat tiles and charts update by themselves within about 5 seconds |
| 2 | Switch the time range (Last hour / 24 hours / 7 days) | Tiles and charts follow the range |
| 3 | **Requests**: filter cache = `exact`, then status, then model; **Clear filters**. Then send a chatbot message with the page open | The table follows each filter; rows are clickable; **Load more** appears when there are many. New requests appear within about 5 seconds without a reload |
| 4 | Open the **Personal details** request | Header with request id (**Copy ID**), status and cache badges; stage bars show where time went (PII redaction, cache lookup, provider call…); provider attempts timeline |
| 5 | Look at **Content** on that request | "Content storage disabled by policy." The local admin shares the demo tenant, whose `default` policy does not store content |
| 6 | **Policies** → **Edit** `default` → turn on **Store redacted prompts and responses in the request log** → save. Send **Personal details** again in a new chatbot chat and open that request | **Content** now shows the prompt with highlighted `[AADHAAR_1]` / `[PAN_1]` chips: only redacted text is ever stored |

Keep **Store redacted content** on for the next tests.

### Test 7: Playground

Sidebar **Playground**.

| # | Do | Expected |
|---|---|---|
| 1 | Type `Call me on 9876543210 about my refund` and press ⌘/Ctrl+Enter | Result card: **what the provider saw** (`[PHONE_1]`) next to **what you received** (the real number); badges for cache, latency, cost, redactions |
| 2 | Send it again | Cache hit, ₹0 |
| 3 | Turn on **Bypass cache** and send again | Always goes to the provider |
| 4 | Send `My number is 919876543210` (country code without `+`) | Still masked as a phone number |

### Test 8: Policies: BLOCK, ALLOW and cache purge

| # | Do | Expected |
|---|---|---|
| 1 | **Edit** `default`: PII mode **Block**, save | Toast confirms; the change applies immediately |
| 2 | Chatbot, new chat, **Personal details** | "For your safety, please remove personal details such as Aadhaar or card numbers and ask again." Nothing reached the AI |
| 3 | **Edit** `default`: PII mode **Allow**, save. Chatbot, new chat, **Personal details**, twice | Answers work, but the second is **not** a cache hit: with ALLOW, raw personal data reaches the provider, so Prahari refuses to cache it |
| 4 | Open that request in **Requests** | Stored content shows `[AADHAAR]` / `[PAN]` masks: even in ALLOW mode, raw values are never written to the database |
| 5 | Set PII mode back to **Redact**, save | Normal behaviour again |
| 6 | **Purge cache** → confirm. Ask the **Common question** in a new chat | "Purged N cache entries"; the question is a **New question** again |
| 7 | Scroll to **Audit trail** | Every change above, newest first, with the action, the time and its details |

### Test 9: Rate limit

1. **Edit** `default`: **Requests per minute** = `2`, save.
2. Chatbot: send three *different* questions quickly. The third gets "Lots of questions right now. Please wait a few seconds and try again."
3. Set it back to `120`, save.

### Test 10: Budget

1. **API keys & budgets** → `paysetu-bot` → **Budget**: daily limit `0.01`, save.
2. Chatbot: ask new questions (repeats are cache hits and cost nothing). Within a few questions it answers "Our assistant has reached its usage budget for now. Please try again later."
3. The key's **Today** bar is full and turns amber and then rose as it fills.
4. Set the daily limit back to `20`, save. The chatbot answers again.

### Test 11: Rotate and revoke keys

| # | Do | Expected |
|---|---|---|
| 1 | **Rotate** `paysetu-bot` | A new key is shown once; the old key is revoked immediately; today's spend carries over to the new key, so the budget bar is unchanged |
| 2 | Chatbot, any message, still using the old key | "The assistant is not configured correctly. Please contact support." |
| 3 | Paste the new key into `.env.local`, restart Tab 3 | The chatbot works again |
| 4 | **Revoke** the new key → confirm | The chatbot shows the "not configured" message on the next message. To continue, create a fresh key and update `.env.local` |
| 5 | Create a key named `docs-bot` | Refused: "Prahari uses this name for its own key. Choose another name." |
| 6 | **Revoke** the existing `docs-bot` → confirm | Refused: "Prahari needs this key for its own features. Rotate it instead." |

### Test 12: Call the gateway directly (developer view)

Create a key on the **API keys & budgets** page, then:

```bash
export PRAHARI_KEY='paste-your-pk_live-key-here'
H=(-H "Authorization: Bearer $PRAHARI_KEY" -H "Content-Type: application/json")
U=localhost:8080/v1/chat/completions
```

| # | Command | Expected |
|---|---|---|
| 1 | `curl -s -D - -o /dev/null $U "${H[@]}" -d '{"model":"prahari/fast","messages":[{"role":"user","content":"My PAN is ABCPE1234F, refund status?"}]}'` | `200`; headers `x-prahari-request-id`, `x-prahari-cache`, `x-prahari-provider`, `x-prahari-redactions: 1`, `x-prahari-redaction-types: PAN=1`, `x-prahari-cost-inr` |
| 2 | Same command again | `x-prahari-cache: exact`, `x-prahari-cost-inr: 0` |
| 3 | `curl -sN $U "${H[@]}" -d '{"model":"prahari/fast","stream":true,"messages":[{"role":"user","content":"Is KYC done for PAN ABCPE1234F?"}]}'` | Server-sent events, word by word; the real PAN appears in the text; ends with `data: [DONE]` |
| 4 | Command 1 with `-H 'x-prahari-pii-mode: block'` | `403`, code `pii_blocked`. A client can make the policy stricter, never looser |
| 5 | `curl -s $U "${H[@]}" -d '{"model":"prahari/fast","n":3,"messages":[{"role":"user","content":"hi"}]}'` | `400`, `"param":"n"` |
| 6 | `curl -s $U "${H[@]}" -d '{"model":"nope","messages":[{"role":"user","content":"hi"}]}'` | `404`, `model_not_found` |
| 7 | `head -c 1100000 /dev/zero \| tr '\0' a \| curl -s $U "${H[@]}" --data-binary @-` | `413`, `request_too_large`: rejected before the body is read in full |
| 8 | `curl -s $U -H "Content-Type: application/json" -d '{}'` | `401`, `invalid_api_key` |
| 9 | `curl -s localhost:8080/v1/models -H "Authorization: Bearer $PRAHARI_KEY"` | The aliases `prahari/fast` and `prahari/smart` |

Any official OpenAI SDK works the same way: set `base_url` to `http://localhost:8080/v1` and use the Prahari key.

### Test 13: Observability

1. `curl -s localhost:9091/actuator/prometheus | grep -E 'prahari_(requests|cache|redactions)' | head` shows counters for the traffic you generated.
2. Optional, full container stack with Prometheus and Grafana:

   ```bash
   docker compose -f deploy/docker-compose.yml --profile app --profile observability up --build
   ```

   The app is served at http://localhost:3000, Prometheus at http://localhost:9090 and Grafana at http://localhost:3001. Stop the Part B processes first to free port 8080.

### Test 14: Juno, the docs assistant (Ask Prahari)

1. Watch the backend log for `Ask Prahari: <n> of <n> documentation chunks searchable by meaning`. The first start embeds every chunk (about 20 s on a laptop); later starts read the vectors from the database.
2. Open http://localhost:5173 and click **Ask Juno about Prahari** in the header (or **Ask Juno** in the bottom dock on a narrow screen, or press Cmd/Ctrl+K). The panel opens on the right with the cursor in the question box. Without a model key (`GEMINI_ENABLED` and `GROQ_ENABLED` both false) no question reaches a model: the panel says no AI model is connected, quotes the best-matching passage and lists the matching sections. Ask "What does the request explorer show?": the sources list the request explorer sections, and each opens at its heading: user guide sections on this site, other files on GitHub. Close the panel and open it again: it starts a new conversation.
3. With `GEMINI_ENABLED=true` and a key in `.env`, restart the backend and ask again. The answer cites numbered sources, and the footer pill shows the provider, the cache outcome and the time; hover it for the gateway request ID. Ask the same question again: the pill says `exact cache hit`.
4. Ask something unrelated to Prahari, such as a cooking question. When no section is close in meaning (MiniLM similarity below 0.25) the panel says it only answers questions about Prahari and makes no model call; when a question passes that check, the model replies `NOT_IN_DOCS` and the panel says the docs do not answer it. Either way it lists the closest sections.
5. In the dashboard, the Requests page lists the written answers under the `docs-bot` key.

### Test 15: User guide

1. Open http://localhost:5173/guide. The chapter list highlights the chapter you are reading as you scroll.
2. Click **Download PDF**. The file has the same text as the page.

### Test 16: Output guard

| # | Do | Expected |
|---|---|---|
| 1 | **Edit** `default`: **Banned phrases in answers** = `working days`, choose **Mask the phrase**, save. Chatbot, new chat: ask how long a refund takes | If the answer contains the phrase, it shows `[REMOVED]` in its place |
| 2 | Open that request in **Requests** | The detail page says what the output guard did |
| 3 | **Edit** `default`: choose **Replace the answer**, save. Ask again in a new chat | The whole answer is replaced by the safe reply |
| 4 | Remove the phrase, save | Answers are unchanged again |

---

## Part D: Results checklist

| Test | Area | Pass? |
|---|---|---|
| 1 | Public website, theme, docs, 404, mobile | ☐ |
| 2 | Live demo: cache guard, PII, outage, demo rate limit | ☐ |
| 3 | Demo viewer read-only, login lockout, admin login | ☐ |
| 4 | Create key, shown once | ☐ |
| 5 | Chatbot: miss, exact, semantic, PII restore, guard refusal, dashboard link, mobile, refresh keeps chat | ☐ |
| 6 | Live feed, filters, request detail, redacted content storage | ☐ |
| 7 | Playground: provider view vs user view, bypass cache | ☐ |
| 8 | BLOCK, ALLOW (no cache, masked storage), purge, audit trail | ☐ |
| 9 | Rate limit | ☐ |
| 10 | Budget | ☐ |
| 11 | Rotate and revoke | ☐ |
| 12 | Direct API: headers, streaming, errors | ☐ |
| 13 | Metrics (and optional Grafana) | ☐ |
| 14 | Juno: opens, answers or lists sections, cites sources | ☐ |
| 15 | User guide and PDF | ☐ |
| 16 | Output guard: mask and replace | ☐ |

---

## Part E: Stop and reset

Press Ctrl+C in tabs 1–3, then:

```bash
docker compose -f deploy/docker-compose.yml down        # keeps the data
docker compose -f deploy/docker-compose.yml down -v     # also deletes all data (fresh start next time)
```

Next time, start from Part B.

## Part F: Troubleshooting

| Problem | Fix |
|---|---|
| `Cannot connect to the Docker daemon` | Open Docker Desktop and wait until it is running |
| `Port 8080 already in use` | `lsof -ti:8080 \| xargs kill` |
| Login fails with the right password | Check `PRAHARI_ADMIN_EMAIL` / `PRAHARI_ADMIN_PASSWORD` in `.env` (12–72 characters), restart the backend |
| "Too many sign-in attempts" | Wait one minute: 5 failures per account per minute |
| Chatbot: "not configured correctly" | Wrong, rotated or revoked key in `.env.local`: create a new key, paste it, restart the chatbot |
| Chatbot: "unavailable right now" | Backend not running: `curl -s localhost:8080/readyz` |
| Semantic cache never hits | Log says `falling back to hashing embeddings`: run `./scripts/fetch-embedding-model.sh` and restart the backend |
| Request detail shows "Content storage disabled by policy" | Expected for the demo tenant: turn on **Store redacted content** in the policy (Test 6) |
| Demo page: "Too many demo runs right now" | Per-visitor limit of 6 scenario runs per minute: wait a minute |
| Dashboard shows old UI or errors after `git pull` | Run `npm install` again in `frontend/` and `examples/paysetu-support/`, then restart the dev servers |

## Part G: Automated checks

The same features are covered by automated tests:

```bash
cd backend && ./mvnw -B verify                                   # all backend tests + coverage, needs Docker
cd frontend && npx tsc -p tsconfig.app.json --noEmit && npm run lint && npx vitest run && npm run build
cd examples/paysetu-support && npx vitest run && npm run build
cd backend && PRAHARI_EVALS=true ./mvnw test -Dtest='*EvalTest' -Dsurefire.failIfNoSpecifiedTests=false   # cache-guard and PII evals
```
