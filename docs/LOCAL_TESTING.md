# Run and test Prahari AI locally, end to end

A handover runbook: set up a laptop, start every part, then walk through each feature in the UI with the expected result. It takes about 30 minutes the first time.

What runs locally:

| Part | URL | Role |
|---|---|---|
| Postgres + pgvector | `localhost:5432` (Docker) | Data, cache vectors, logs |
| Prahari backend | http://localhost:8080 | The gateway and admin API |
| Prahari dashboard | http://localhost:5173 | Landing page, public demo, admin dashboard |
| PaySetu chatbot | http://localhost:5174 | Example customer app that calls the gateway |

Answers come from the built-in **simulated AI** unless Gemini or Groq keys are configured. Everything else (masking, cache, guard, budgets, limits, failover, dashboard) is real.

---

## Part A: One-time setup

**A1. Check the tools.** Each command must work:

```bash
docker --version   # Docker Desktop installed and running (whale icon in the menu bar)
java -version      # must say 21
node -v            # 22 or newer
```

**A2. Go to the project and update it:**

```bash
cd prahari-ai
git switch main && git pull --ff-only
```

**A3. Create the settings file** (skip if `.env` already exists):

```bash
cp .env.example .env
```

Open `.env` and set these two lines; leave the rest as is:

```
PRAHARI_ADMIN_EMAIL=admin@prahari.local
PRAHARI_ADMIN_PASSWORD=Admin-Pass-2026
```

The password needs at least 12 characters. These values are your dashboard login. `.env` is git-ignored; never commit it.

**A4. Download the embedding model** (about 90 MB, once):

```bash
./scripts/fetch-embedding-model.sh
```

**A5. Install the frontend packages** (once):

```bash
(cd frontend && npm install)
(cd examples/paysetu-support && npm install)
```

---

## Part B: Start everything

Use four terminal tabs.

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

Wait for `Started PrahariGatewayApplication`. Keep the tab open.

**B3. Tab 2: dashboard**

```bash
cd frontend && npm run dev
```

**B4. Tab 3: chatbot.** Start it in Test 4; it needs an API key first.

**B5. Tab 4: health check**

```bash
curl -s localhost:8080/readyz
```

Expected: `{"status":"UP"}`.

---

## Part C: Test checklist

### Test 1: Public website

1. Open http://localhost:5173. The landing page loads.
2. Click **Docs**. Quickstart code for Python, Node, Java and curl, plus header and error tables.
3. Toggle dark mode. The whole site switches theme.

### Test 2: Public live demo (no login)

Open http://localhost:5173/demo, pick each scenario and click **Run scenario**.

| Scenario | Expected |
|---|---|
| Cache | 5 steps: `miss`, `exact`, `semantic`, `miss`, `guard_blocked` (the ₹5000 question is not served the ₹500 answer) |
| PII | "Provider received" shows placeholders such as `[AADHAAR_1]`; "User received" shows the real values restored |
| Outage | The primary provider fails and the backup answers; after 5 failures the circuit opens and the last request skips the broken provider |

### Test 3: Admin login

1. Open http://localhost:5173/login.
2. Sign in with the email and password from A3. You land on **Overview**.

### Test 4: Create an API key and start the chatbot

1. Sidebar **Keys**, then **Create key**.
2. Name `paysetu-bot`, policy `default`, daily limit `20`, monthly limit `200`. Create.
3. Copy the `pk_live_...` value. It is shown only once.
4. Tab 3:

   ```bash
   cd examples/paysetu-support
   cp .env.example .env.local
   ```

   Paste the key after `PRAHARI_API_KEY=` in `.env.local` and save. Then:

   ```bash
   npm run dev
   ```

5. Open http://localhost:5174.

### Test 5: The chatbot, as a customer

Keep **what Prahari did** turned on. Click **New chat** between steps: the cache is shared across customers on the first message of a conversation.

| # | Do | Expected in the side panel |
|---|---|---|
| a | **Common question** ("How do I reset my UPI PIN?") | **New question**, roughly 700-900 ms, a small ₹ cost |
| b | New chat, same question | **Answered from cache**, about 20 ms, ₹0 |
| c | New chat, **Same meaning** | **Answered from cache (same meaning)** with a similarity score |
| d | New chat, **Personal details** | **Masked Aadhaar, PAN**; the reply shows your real values |
| e | New chat, **Amount ₹500**; new chat, **Amount ₹5,000** | For ₹5,000: **Cache refused: details differ**, similarity about 0.99 |
| f | A follow-up in the same chat | The conversation continues |
| g | **Open in Prahari dashboard** on any message | That exact request opens in the dashboard |

The counters at the top of the panel (messages, from cache, PII masked, AI cost) go up as you chat.

### Test 6: The dashboard, as an admin

1. **Overview**: requests, cache hit rate, ₹ spent and saved, charts. Put the chatbot next to it and send a message: it appears in the live feed within a second.
2. **Requests**: filter by cache `exact`; use **Load more** if shown.
3. Open the **Personal details** request:
   - the stage waterfall shows the time per pipeline step and the gateway overhead;
   - the prompt is stored redacted (`[AADHAAR_1]`): raw values are never saved;
   - the provider attempts are listed.

### Test 7: Playground

Sidebar **Playground**. Send a message that contains a phone number. The result shows what the provider saw next to what the user saw, with cache badge, latency and cost. Send it again for a cache hit.

### Test 8: Policy blocks PII

1. **Policies**, edit `default`, set PII mode to **BLOCK**, save. Changes apply immediately.
2. Chatbot, new chat, **Personal details**: a friendly message asks you to remove personal details.
3. Set `default` back to **REDACT** and save.
4. The **Audit trail** on the same page lists both changes with your email.

### Test 9: Rate limit

1. Edit `default`: **Requests per minute** = `2`, save.
2. In the chatbot, send three different questions quickly. The third answer is "Lots of questions right now…".
3. Set it back to `120`.

### Test 10: Budget

1. **Keys**, `paysetu-bot`, **Budget**: daily limit `0.10`, save.
2. Ask 2-3 new questions (repeats are cache hits and cost nothing). The chatbot answers that it "has reached its usage budget".
3. The key's **Today** bar shows the budget as used.
4. Set the daily limit back to `20`.

### Test 11: Revoke a key

1. **Keys**, **Revoke** `paysetu-bot`, confirm.
2. Any chatbot message now says the assistant "is not configured correctly".
3. To continue: create a new key, paste it into `.env.local`, restart Tab 3.

### Test 12: Read-only demo viewer

1. **Sign out**, then **Continue as demo viewer (read-only)** on the login page.
2. Every page is visible, but create, edit and revoke actions are hidden.

### Test 13: API docs and a direct API call

1. Open http://localhost:8080/api/v1/docs (Swagger UI).
2. Call the gateway the way an app would, with a key from the Keys page:

   ```bash
   export PRAHARI_KEY='paste-your-pk_live-key-here'
   curl -i localhost:8080/v1/chat/completions \
     -H "Authorization: Bearer $PRAHARI_KEY" \
     -H "Content-Type: application/json" \
     -d '{"model":"prahari/fast","messages":[{"role":"user","content":"My PAN is ABCPE1234F, refund status?"}]}'
   ```

   Look for `x-prahari-cache`, `x-prahari-redaction-types: PAN=1` and `x-prahari-cost-inr` in the response headers.

---

## Part D: Stop

Press Ctrl+C in tabs 1-3, then:

```bash
docker compose -f deploy/docker-compose.yml down        # keeps the data
docker compose -f deploy/docker-compose.yml down -v     # also deletes the data
```

Next time, start from Part B.

## Part E: Troubleshooting

| Problem | Fix |
|---|---|
| `Cannot connect to the Docker daemon` | Open Docker Desktop and wait until it is running |
| `Port 8080 already in use` | `lsof -ti:8080 \| xargs kill` |
| Login fails | Check `PRAHARI_ADMIN_EMAIL` / `PRAHARI_ADMIN_PASSWORD` in `.env`, restart the backend |
| Chatbot: "not configured correctly" | Wrong or revoked key in `.env.local`: create a new key, paste it, restart the chatbot |
| Chatbot: "unavailable right now" | Backend not running: `curl -s localhost:8080/readyz` |
| No demo key printed in the backend log | Expected on an existing database: the demo key is printed only on first creation. Create a key in the dashboard |
| Backend fails on the embedding model | Run `./scripts/fetch-embedding-model.sh` |

## Automated checks

The same features are covered by tests:

```bash
cd backend && ./mvnw -B verify                          # backend, needs Docker
cd frontend && npx vitest run                           # dashboard
cd examples/paysetu-support && npx vitest run           # chatbot
```
