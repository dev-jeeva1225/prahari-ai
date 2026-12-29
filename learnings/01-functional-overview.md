# 01 · Functional overview: what Prahari does and for whom

> Read this first. It explains the product in plain language, with no code. Every behaviour
> described here is taken from the code as deployed in Dec 2026 (through PR #72); file pointers
> are given so you can check. Terms in **bold** are defined in the [glossary](#glossary) at the end.

---

## 1. The one-paragraph summary

Prahari AI is an **LLM gateway**. It sits between an application and the companies that sell
access to large language models (Google Gemini, Groq, and others). The application talks to
Prahari exactly as it would talk to OpenAI. Prahari then does four jobs on every request:
it **hides personal data** before it leaves the company, **answers repeat questions from a
cache** so they cost nothing, **enforces spend and rate limits** per API key, and **switches to
a backup provider** when the main one fails. A web **dashboard** shows what happened to every
request. "Prahari" means "guard" in Hindi.

```mermaid
flowchart LR
  U["End customer"] --> APP["Company app<br/>(for example a support chatbot)"]
  APP -- "OpenAI-style request<br/>with a Prahari API key" --> P["Prahari gateway"]
  P -- "redacted request" --> Q["Groq"]
  P -. "fallback" .-> G["Gemini"]
  P -. "demo and tests" .-> S["Simulated provider"]
  P --> DB[("Postgres + pgvector<br/>cache, logs, budgets")]
  ADM["Platform team"] --> D["Prahari dashboard"]
  D --> P
```

---

## 2. Who uses Prahari

| Person | What they want | What they touch |
|---|---|---|
| **Platform team** (the people who run Prahari) | One place to control AI cost, privacy and reliability for every team | The dashboard: API keys, budgets, policies, request explorer |
| **App developer** | Add AI features without writing caching, PII masking or failover code | Only the base URL and the API key in their OpenAI SDK |
| **End customer** | Ask a question and get a correct answer | Nothing. They never see Prahari |
| **Dashboard viewer** (for example a manager, or a visitor to the public demo) | See spend, savings, cache hits and redactions | A read-only dashboard session |

The repository also contains **PaySetu**, a fictional payments company whose support chatbot
uses Prahari (`examples/paysetu-support/`). It plays the "company app" role in the diagrams.

### Key takeaways

- Developers integrate by changing one setting: the base URL.
- End customers are invisible to Prahari's configuration; they only benefit from it.
- Humans manage Prahari through the dashboard; programs use it through the `/v1` API.

---

## 3. The three problems Prahari solves

### Problem 1: repeat questions cost money

A support bot hears "How do I reset my UPI PIN?" hundreds of times a day. Each time, the app
pays a model provider to generate almost the same answer. Nobody sets a spending limit, so the
bill grows silently.

**What Prahari does:**

- **Exact cache.** If the same question (same system prompt, same conversation, same
  parameters) was answered before, the stored answer is returned. No provider call, zero cost.
- **Semantic cache.** If a *differently worded* question with the same meaning was answered
  before, that answer is reused too. "how do I reset my password" can reuse the answer to
  "How do I reset my password?".
- **Entity guard.** The semantic cache refuses to reuse an answer when a detail differs, for
  example "transfer ₹500 to Ravi" versus "transfer ₹5000 to Ravi". A plain semantic cache would
  happily return the wrong answer, because the two sentences look almost identical to an
  embedding model (similarity above 0.99; the ₹500 vs ₹5000 refund pair measured 0.9965 locally).
- **Budgets in INR.** Each API key can have a daily and a monthly rupee limit. When it is used
  up, requests are refused instead of spending more.
- **Rate limits.** Each key has a requests-per-minute and a tokens-per-minute limit.

### Problem 2: personal data leaks to third-party models

Customers paste their Aadhaar number, PAN, phone number or UPI ID into chats. Without a guard,
those values are sent to an external model provider and may be stored in logs and caches.

**What Prahari does:**

- Detects Indian personal data: Aadhaar (with the Verhoeff checksum, or without it when the
  text labels the number an Aadhaar, including 16-digit Virtual IDs), PAN and GSTIN (which
  embeds a PAN; masked as `PAN`), payment cards (Luhn checksum), UPI IDs, IFSC codes, Indian
  mobile numbers and emails. It also detects bank account numbers with a label, postal addresses
  with a PIN code, and the terms on the policy's own deny-list. Passwords and keys, and
  person names, are opt-in.
- Replaces each value with a **placeholder** such as `[AADHAAR_1]` before the provider sees
  the request.
- Puts the real values back into the answer for the customer (**restore**), even when the
  answer is streamed word by word.
- Stores only redacted text in the cache, and stores prompt and response text in the request
  log only if the key's policy allows it (`store_content`, off by default).
- A policy can instead **block** any request that contains personal data.
- A policy can also list **banned phrases** for answers. Prahari masks each phrase as `[REMOVED]`,
  or replaces the whole answer with a safe reply. In a streamed answer, the text before the phrase
  has already reached the customer (ADR-0016).

### Problem 3: provider outages

LLM providers have incidents, return `503 Service Unavailable`, or rate-limit you with `429`.
If your feature depends on one provider, it goes down with it.

**What Prahari does:**

- A **model alias** such as `prahari/smart` maps to an ordered list of providers
  (Groq, then Gemini, then `simulated-primary` when no real provider is configured, in `application.yml`).
  Real traffic therefore has a backup only when both Groq and Gemini are configured.
- If the first provider fails with a retryable error (timeout, 408, 429, 5xx, connection failure,
  or 401/402/403/404, which mean Prahari's own provider key or model name is wrong),
  Prahari tries the next one. The app sees one successful answer.
- A **circuit breaker** per provider stops calling a provider that keeps failing, so requests
  do not each wait for a timeout.

### Key takeaways

- Cost: exact cache, guarded semantic cache, INR budgets, rate limits.
- Privacy: detect, mask, restore; never store raw personal data.
- Reliability: ordered fallback chains plus circuit breakers.

---

## 4. How an app talks to Prahari

Prahari speaks the **OpenAI chat completions API**. Any OpenAI SDK works; only the base URL
and the key change. From the README:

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

Every response carries headers that explain what the gateway did
(`GatewayService.headers` in `backend/src/main/java/ai/prahari/gateway/GatewayService.java`):

| Header | Meaning | Example |
|---|---|---|
| `x-prahari-request-id` | ID to find this request in the dashboard | `req_018f3c...` |
| `x-prahari-cache` | `miss`, `exact`, `semantic`, `guard_blocked` or `bypass`. `guard_blocked` means that a close stored answer was refused because a detail differed, and the AI answered instead; the request itself was not blocked | `exact` |
| `x-prahari-cache-similarity` | Similarity of the cache match, or of the best candidate | `0.9612` |
| `x-prahari-provider` | Who answered: a provider name, or `cache` | `simulated-primary` |
| `x-prahari-redactions` | How many distinct personal-data values were masked | `2` |
| `x-prahari-redaction-types` | Types and counts, never values (sent only when at least one value was masked) | `AADHAAR=1,PAN=1` |
| `x-prahari-cost-inr` | Cost of this call at list price, in rupees (non-streaming only) | `0` on a cache hit |
| `x-prahari-fallbacks` | Failed or skipped provider attempts before success (sent only when non-zero) | `1` |
| `x-prahari-redacted-prompt` | The last user message as the provider received it, base64url UTF-8 (only when the request sent `x-prahari-show-redacted: true`) | `TXkgUEFOIGlzIFtQQU5fMV0` |
| `x-prahari-output-guard` | What the output guard did and how many phrases it found (only when it found one; live streams do not carry it) | `mask=1` |

A caller can make behaviour **stricter** for one request, never looser
(`gateway/ClientOptions.java`):

- `x-prahari-cache-control: no-store` skips both cache read and cache write.
- `x-prahari-pii-mode: redact|block|allow` asks for a PII mode. The gateway uses the stricter
  of this and the key's policy, in the order `ALLOW < REDACT < BLOCK`. Asking for `allow` on a
  `REDACT` key still redacts.
- `x-prahari-show-redacted: true` returns the masked copy of the last user message in
  `x-prahari-redacted-prompt`. It changes nothing else. PaySetu uses it to show "Sent to AI".

### Key takeaways

- The API is OpenAI-compatible, so SDK retry and error handling keep working.
- The `x-prahari-*` headers make every gateway decision visible to the caller.
- Per-request headers can only tighten the key's policy.

---

## 5. Scenarios, step by step

The scenarios below use the default setup: the model alias `prahari/fast`, whose chain is two
**simulated providers** (`simulated-primary`, about 700 ms per answer, then
`simulated-fallback`), and the demo tenant's `default` policy created by
`tenancy/TenantBootstrap.java`:

| Policy field | Default value |
|---|---|
| PII mode | `REDACT`, all 10 standard types (secrets and person names are opt-in and off) |
| Exact cache / semantic cache | on / on |
| Similarity threshold | 0.90 |
| Cache time-to-live | 86,400 s (24 h) |
| Allowed models | all |
| Rate limits | 120 requests/min, 200,000 tokens/min |
| Store prompt and response text in logs | off |

Cost values in the sample headers are marked *illustrative*; the exact figure depends on token
counts and list prices in the `model_pricing` table.

### Scenario A: a first-time question (cache miss)

**Request**

```http
POST /v1/chat/completions
Authorization: Bearer pk_live_<40 characters>
Content-Type: application/json

{"model":"prahari/fast","temperature":0,
 "messages":[{"role":"user","content":"How do I reset my password?"}]}
```

**What happens**

1. The controller checks the API key **before reading the body**, so a caller with a bad key
   learns nothing and costs no memory.
2. The body is validated: `model` exists, `messages` is a non-empty array, `n` is 1.
3. Two **token buckets** are charged: 1 request, and the estimated tokens.
4. PII detection runs. Nothing is found.
5. Cache lookup: no exact match. The prompt is turned into a 384-number **embedding** and the
   five nearest cached prompts in the same **scope** are fetched. None is close enough.
6. A **budget hold** is reserved for the estimated cost.
7. The provider chain is called. `simulated-primary` answers.
8. The hold is **settled** with the actual cost.
9. The answer (redacted form) is stored in the cache for 24 hours.
10. PII is restored (nothing to restore here) and the response is returned.
11. A request-log row and a live dashboard event are written **asynchronously**.

**Response headers**

```http
HTTP/1.1 200
x-prahari-request-id: req_...
x-prahari-cache: miss
x-prahari-provider: simulated-primary
x-prahari-redactions: 0
x-prahari-cost-inr: 0.000412        (illustrative)
```

The body is a normal OpenAI `chat.completion` object.

### Scenario B: the same question again (exact hit)

Send the identical request again (extra spaces inside a line do not matter; the key
normalizes them).

1. Auth, validate, rate limit and PII run as before.
2. The **exact hash** matches a stored entry. The provider is not called.
3. No budget is reserved: a cache hit costs nothing.
4. The saved amount (what the call would have cost at the primary provider's list price) is
   recorded as `saved_inr` for the dashboard.

```http
x-prahari-cache: exact
x-prahari-cache-similarity: 1.0000
x-prahari-provider: cache
x-prahari-cost-inr: 0
```

The load test measured exact hits at p50 13 ms and p95 33 ms, against roughly 700 ms for the
simulated provider (`loadtest/results/local-2026-12-10.md`).

### Scenario C: a reworded question (semantic hit)

```json
{"role":"user","content":"how do I reset my password"}
```

1. No exact match (the text differs).
2. The embedding of the new prompt is compared with cached prompts in the same scope.
   The best candidate is above the 0.90 threshold.
3. The **entity fingerprints** of both prompts are equal (there are no numbers, names, dates
   or other details in either).
4. The **content guard** finds no swapped words (see Scenario D).
5. The cached answer is served.

```http
x-prahari-cache: semantic
x-prahari-cache-similarity: 0.97..   (the actual similarity of the match)
x-prahari-provider: cache
```

The demo's cache scenario uses exactly these two prompts (`demo/DemoScenarios.runCache`).

### Scenario D: "transfer ₹500" versus "transfer ₹5000" (guard blocked)

First request: `Please transfer ₹500 to Ravi today`. It misses and is cached.

Second request: `Please transfer ₹5000 to Ravi today`.

1. No exact match.
2. The semantic search finds the ₹500 prompt with very high similarity.
3. The entity fingerprints differ. The first is `name:ravi|num:500:inr|time:today` and the
   second is `name:ravi|num:5000:inr|time:today` (`cache/EntityFingerprint.of`).
4. The candidate is **refused**. The request goes to the provider like a miss.

```http
x-prahari-cache: guard_blocked
x-prahari-cache-similarity: 0.99..   (similarity of the refused candidate)
x-prahari-provider: simulated-primary
```

The guard also refuses near-duplicates that differ by a name ("pay Ravi" vs "pay Amit"), a
date, an order ID, a negation ("can" vs "can't"), a direction word ("enable" vs "disable"), a
scale word ("5 lakh" vs "5 crore"), and a swapped modifier ("shipping policy" vs "return
policy"). The cache eval measured a false-hit rate of 0% with the guard versus 48.1% without
it at threshold 0.90 (216 must-miss pairs), and 4.8% (1 of 21) on a held-out set that was never
used for tuning (`evals/results/cache-eval.md`).

### Scenario E: a message with Aadhaar and PAN (masked, then restored)

**Request**

```json
{"model":"prahari/fast",
 "messages":[{"role":"user",
   "content":"Please update my KYC. Aadhaar 2345 6789 0124, PAN ABCPE1234F."}]}
```

(All values here are synthetic test data from the repository. The Aadhaar number passes the
Verhoeff check, so it is detected.)

**What the provider receives**

```text
Please update my KYC. Aadhaar [AADHAAR_1], PAN [PAN_1].
```

**What the provider answers** (the simulated provider echoes placeholders on purpose, so the
round trip is visible)

```text
Your KYC details are received. Verification usually finishes within 24 hours, and you will
get a notification when it is complete. For reference, I used these details: [AADHAAR_1], [PAN_1].
```

**What the customer receives**

```text
... For reference, I used these details: 2345 6789 0124, ABCPE1234F.
```

**Headers**

```http
x-prahari-redactions: 2
x-prahari-redaction-types: AADHAAR=1,PAN=1
```

What is stored: the cache holds the redacted prompt and answer (with placeholders). The
placeholder-to-value map lives only in memory for this one request. A second customer who sends
the same sentence with a *different* Aadhaar number gets the same redacted prompt, so it can be
a cache hit, and the answer is restored with **their own** number (ADR-0003).

The same value always gets the same placeholder within a request. `+91 98765 43210` and
`9876543210` are the same phone number and share `[PHONE_1]`.

If a caller types a placeholder themselves, for example `[PHONE_1]`, Prahari breaks it with an
invisible zero-width space before redaction. Restore will never turn typed text into someone
else's real value.

### Scenario F: a key with a BLOCK policy

The platform team sets a key's policy to `BLOCK`, or the caller sends
`x-prahari-pii-mode: block`.

```http
HTTP/1.1 403
{"error":{"message":"Request blocked: it contains personal data ([AADHAAR]) and this key's policy is BLOCK.",
          "type":"permission_error","param":null,"code":"pii_blocked"}}
```

The message names the **types** only, never the values. Nothing is sent to a provider and
nothing is cached. The PaySetu chatbot turns `pii_blocked` into "For your safety, please remove
personal details such as Aadhaar or card numbers and ask again."

### Scenario G: the budget is used up

The key has a daily limit of ₹50 (the demo key's default), and today's spend plus open holds
plus this request's estimate would exceed it.

```http
HTTP/1.1 429
{"error":{"message":"The daily budget for this API key is exhausted.",
          "type":"insufficient_quota","param":null,"code":"insufficient_quota"}}
```

`insufficient_quota` is the code OpenAI itself uses, so SDKs already understand it. Notes:

- The check happens **after** the cache. A cached answer is still served when the budget is
  exhausted, because it costs nothing.
- Budget periods follow the Indian calendar day and month (Asia/Kolkata time zone).
- The public demo key's spend is reset every hour by a scheduled job, so visitors cannot use it
  up for everyone.

### Scenario H: too many requests (rate limited)

The key's policy allows 120 requests per minute. Request number 121 in quick succession:

```http
HTTP/1.1 429
Retry-After: 1
{"error":{"message":"Rate limit exceeded for this API key. Retry after 1s.",
          "type":"rate_limit_error","param":null,"code":"rate_limit_exceeded"}}
```

`Retry-After` tells the SDK how long to wait. Tokens refill continuously (capacity / 60 per
second), not all at once at the start of each minute. There is also a tokens-per-minute bucket,
charged with an estimate (prompt length / 4, plus `max_tokens` or 512).

### Scenario I: the primary provider is down (failover)

The alias chain is `simulated-primary` → `simulated-fallback`. The primary returns `503`.

1. Attempt 1: `simulated-primary` fails with 503. It is retryable, so the router moves on.
2. Attempt 2: `simulated-fallback` succeeds.
3. The circuit breaker for the primary records a failure.

```http
x-prahari-provider: simulated-fallback
x-prahari-fallbacks: 1
```

After enough failures (at least 5 calls in the window, 50% or more failing), the primary's
circuit **opens**. Later requests skip it without a network call; the dashboard shows those
attempts as `skipped`. After 15 s the breaker lets 2 trial calls through to see if the provider
has recovered.

The demo's outage scenario shows this on six requests: all six succeed (`DemoScenarios.runOutage`).
It uses a private circuit-breaker registry and a fault plan that applies to that run only, so
one visitor's simulated outage never affects anyone else.

What does **not** fall back: a `400`-class rejection of the request itself (for example a
content-policy refusal or a bad parameter). That is returned at once, because another provider
would reject it too. If every provider fails, the caller gets `503 all_providers_failed` with a
`Retry-After` when the last provider sent one, or `502` when the failures point to Prahari's own
configuration (a provider rejected its API key or model name).

### Scenario J: a streamed answer

```json
{"model":"prahari/fast","stream":true,
 "messages":[{"role":"user","content":"My phone is 9876543210. How do I reset my UPI PIN?"}]}
```

The response is a stream of **Server-Sent Events**:

```text
HTTP/1.1 200
Content-Type: text/event-stream
x-prahari-cache: miss
x-prahari-provider: simulated-primary
x-prahari-redactions: 1
x-prahari-redaction-types: PHONE=1

data: {"id":"chatcmpl-...","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"To"},"finish_reason":null}]}

data: {"id":"chatcmpl-...","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":" reset"},"finish_reason":null}]}

...

data: {"id":"chatcmpl-...","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]
```

Points to notice:

- Prahari reads the **first chunk** from the provider before it sends any headers. If the
  provider fails before its first token, Prahari can still fall back to the next one.
- After the first byte is sent, switching providers is impossible. A later failure is
  reported inside the stream as a `data: {"error":{...}}` event, then `data: [DONE]`.
- A placeholder can be split across chunks, for example `[PHO` then `NE_1]`. Prahari holds
  back at most a few characters until it knows whether a placeholder is forming, then restores
  it. The customer never sees a placeholder.
- `x-prahari-cost-inr` is not sent for streams, because headers go out before usage is known.
- A completed stream (`finish_reason: stop`) is cached, and a later identical request can be
  served from cache as a stream or as a normal JSON response.

### Scenario K: tool calls (function calling)

An app sends `tools` so the model can ask the app to run a function, such as `get_balance`.

1. The request has `tools`, so caching is **bypassed** (`x-prahari-cache: bypass`; the
   internal reason on the request context is `tools_present`). Tool results depend on live data.
2. Earlier assistant turns in the history can contain `tool_calls[].function.arguments` with
   user data. Prahari redacts those arguments too, before the provider sees them.
3. When the model answers with a tool call whose arguments contain placeholders, Prahari
   restores the real values, so the app's function receives `9876543210`, not `[PHONE_1]`.
   This also works in streams, where arguments arrive in pieces.

### Scenario L: a dashboard visitor in read-only demo mode

1. A visitor opens the public site. Its header (the bottom bar on phones and tablets) shows
   **Sign in** when signed out and **Dashboard** when signed in. The visitor clicks the demo sign-in, and the browser calls
   `POST /api/v1/auth/demo`.
2. The server issues a session for the shared demo viewer account with role `VIEWER`.
3. The visitor can see the overview, the request list, request details with a per-stage
   timing waterfall, keys, budgets and policies.
4. Any write (create a key, edit a policy, purge the cache) returns `403` with
   "This account is read-only."
5. The live feed shows each finished request. Live events never carry prompt or response
   text or key identifiers.
6. To act as the admin, the visitor clicks **Sign in as admin** (sidebar) or **Sign in**
   (read-only banner). The demo session ends, the login page opens at `/login?next=<path>`,
   and after signing in the admin returns to the page they were on.
7. The demo policy has `store_content` off, so request details show no text either.
   Anything the PII detector misses (names while name detection is off, unusual addresses) is
   therefore never shown to other anonymous visitors.
8. An operator can switch the demo off with `PRAHARI_DEMO_ENABLED=false`. Then the sign-in page
   hides the demo button (it asks `GET /api/v1/auth/options`), open demo sessions stop working,
   the live demo scenarios answer `404`, and the Playground needs a signed-in user.

### Scenario M: an admin creates, rotates and revokes keys

An `OWNER` or `ADMIN` signs in with email and password (created from the
`PRAHARI_ADMIN_EMAIL` / `PRAHARI_ADMIN_PASSWORD` environment variables at start-up).

- **Create.** Choose a name, a policy and optional daily and monthly INR limits. The response
  contains the full key, for example `pk_live_AbC12345<32 more characters>`, **exactly once**.
  Only a keyed hash is stored, so nobody can see it again.
- **Rotate.** Prahari issues a new key with the same name, policy and budget, copies today's
  and this month's spend onto it (so rotation does not reset a budget), and revokes the old key.
  Rotating a revoked key is refused with `409`.
- **Revoke.** The key stops working at once on this instance. Other instances drop their
  15-second cached copy within that time.
- **Change budget or policy.** Takes effect immediately on this instance.
- **Built-in keys.** Prahari uses the keys `demo-support-bot` and `docs-bot` itself. No new key can
  take these names. You can rotate the built-in keys, but revoking them is refused with `409`.
- Every change is written to an append-only **audit log** visible on the Policies page.

### Scenario N: the PaySetu chatbot story

PaySetu is a fictional UPI payments app. Its customer-support chatbot
(`examples/paysetu-support/`) shows how a product team would use Prahari.

```text
Customer's browser ──> PaySetu server (/api/chat, holds the key) ──> Prahari ──> Gemini / Groq / simulated
```

1. A customer types "How do I reset my UPI PIN?". The browser posts the conversation to
   PaySetu's own server at `/api/chat`. The Prahari key never reaches the browser.
2. The server (`api/chat.ts`, logic in `server/chat.ts`) first applies a per-visitor limit
   (8 messages a minute, 60 a day; `server/visitorLimit.ts`). It validates the conversation
   (last message from the customer, customer messages up to 2,000 characters), keeps only the
   latest 20 messages and at most 12,000 characters so long chats keep working
   (`shared/history.ts`), and adds PaySetu's system prompt.
3. It calls Prahari with the standard `openai` SDK: `temperature: 0.2` (low, so answers are
   consistent and cacheable), `max_tokens: 400`, model from `PRAHARI_MODEL` (default
   `prahari/smart`).
4. It reads the `x-prahari-*` headers and returns them to the browser as `meta`.
5. A "What Prahari did" panel (`src/Inspector.tsx`) explains them in plain words: "Answered
   from cache", "Cache refused: details differ", "Aadhaar, PAN masked", the provider and the
   cost. Its **This answer** tab shows one answer with Older / Newer stepping; **All answers**
   lists every answer in one line each.
6. If Prahari returns an error, the server maps it to friendly text: budget exhausted,
   too many questions, remove personal details, or "unavailable right now".
7. A left **Chats** sidebar (`src/ChatSidebar.tsx`) has New chat, the current chat, up to 10
   past chats, delete per chat, Clear all and a theme toggle. Below 1280 px wide it opens as a
   drawer. Chats live in `sessionStorage` (`paysetu-chat-v1` for the open chat,
   `paysetu-past-chats-v1` for past ones), so they survive a refresh but not a closed tab.

The cache helps most on the **first message** of a conversation, because later messages carry
the conversation history, which is part of the cache scope.

### Key takeaways

- Each request ends in one cache outcome: `exact`, `semantic`, `miss`, `guard_blocked` or `bypass`.
- Personal data is masked on the way out and restored on the way back, including in streams
  and tool-call arguments.
- Errors use OpenAI's error format with standard codes, so existing SDK logic works.
- Failover happens only before the first streamed byte.

---

### Scenario O: a visitor asks the docs a question

1. On any public page except sign-in, a visitor clicks **Ask Juno about Prahari** in the header
   (**Ask Juno** in the bottom bar on phones and tablets) or presses Cmd/Ctrl+K. The visitor types
   "What does the request explorer show?" into the panel and presses Enter.
2. The backend searches more than 800 documentation chunks two ways: by keywords (BM25) and by
   meaning (the same MiniLM model the cache uses). It merges the two rankings and keeps the
   six best sections.
3. It sends those sections, numbered, and the question to the model **through Prahari
   itself**, with the `docs-bot` key. So the call is masked, cached, budgeted and logged like
   any app's call, and it appears in the demo dashboard.
4. The model must cite each statement, such as "it shows each stage's timing [2]". Prahari removes citation
   numbers that name no section and refuses to show an answer with no citation.
5. The visitor sees the answer, numbered sources, and a trace line: provider, cache outcome,
   latency and request ID. User guide sources open the guide on this site. Other sources open the
   section on GitHub.
6. Asked something unrelated to Prahari, it usually does not call the model at all: when no
   section is close in meaning, it says it only answers questions about Prahari and shows the
   closest sections. A question that slips past that check reaches the model, which replies
   `NOT_IN_DOCS`. With no model configured (locally, for example), it shows the matching sections.

### Key takeaways

- The docs assistant is a customer of the gateway, so it shows the product at work.
- Every answer points to its source, and every "no answer" still gives the visitor a place
  to read.

## 6. What Prahari does NOT do

Being clear about limits is part of understanding a system. From the README roadmap, the code
and the docs:

| Not done | Why it matters |
|---|---|
| Detect every kind of free-text personal data | Rules cover 10 types (IDs, cards, phones, emails, labelled accounts, addresses with a PIN code, deny-list terms), plus passwords and keys when the policy includes `SECRET` (ADR-0017). Names are masked only when the operator turns on the name model and the policy includes `PERSON` (ADR-0015); it found 28 of 31 names on the held-out set. Otherwise a name typed in a prompt goes to the provider, as does a date of birth or a medical condition written in words. |
| Prompt-injection detection | No classifier for malicious prompts. |
| Cache tool-using, high-temperature, multi-choice or image requests | These are bypassed on purpose: their answers vary or depend on live data. |
| Guarantee zero false semantic hits | The guard is heuristic. The held-out eval still found 1 false hit in 21 ("Mark the invoice as paid" vs "as unpaid"). |
| Fall back in the middle of a stream | Once bytes reach the client, a failure is reported in-band and the client must retry. |
| Bill customers | Costs are estimates at list price, shown in INR. |
| Single sign-on, row-level security, OpenTelemetry tracing, Kubernetes, multimodal requests, an MCP server | Listed as non-goals for v1 in the README and `docs/PLAN.md`. |
| Keep request logs through a crash | Logs are queued in memory; queued entries are lost if the process dies. Budgets are settled synchronously, so money tracking is not affected. |
| Provide answer quality | The simulated provider returns canned answers. Real quality comes from Gemini or Groq when configured. |

### Key takeaways

- Prahari protects structured Indian identifiers, not all personal data.
- Its cache is conservative: it prefers a miss to a wrong answer.

---

## Glossary

| Term | Meaning |
|---|---|
| **API key** | A secret string (`pk_live_` + 40 characters) that identifies a calling application. Each key belongs to a tenant and has a policy and an optional budget. |
| **Alias / model alias** | A Prahari model name like `prahari/fast` that maps to an ordered chain of real provider models. |
| **Audit log** | An append-only list of admin changes. The database stores who made each change; the Policies page shows the action, its details and the time, but not the person. |
| **Budget** | A daily and/or monthly spending limit in rupees for one API key. |
| **Budget hold / reservation** | An amount set aside before a provider call, like a card authorization hold; replaced by the actual cost afterwards. |
| **Bypass** | Cache outcome when caching does not apply (policy off, `no-store`, tools present, high temperature, and so on). |
| **Cache hit / miss** | A hit serves a stored answer; a miss calls the provider. |
| **Checksum** | A digit computed from the other digits, used to detect typos. Prahari uses it to reject look-alike numbers. |
| **Circuit breaker** | A switch per provider that "opens" after repeated failures, so calls skip that provider for a while. |
| **Content guard** | A second check on semantic hits that looks for swapped words next to shared words ("shipping policy" vs "return policy"). |
| **Embedding** | A list of numbers (384 here) that represents a sentence's meaning; similar sentences have similar lists. |
| **Entity fingerprint** | A compact list of the details that change meaning (numbers, names, dates, IDs, negations). Two prompts must have equal fingerprints for a semantic hit. |
| **Entity guard** | The rule that refuses a semantic hit when fingerprints differ. Outcome `guard_blocked`. |
| **Failover / fallback** | Trying the next provider in the chain after a retryable failure. |
| **Gateway** | A server that sits in front of other services and applies shared rules (auth, limits, logging) to every call. |
| **INR** | Indian rupees (₹). |
| **LLM** | Large language model, for example Gemini. |
| **Live events** | The real-time feed of finished requests pushed to open dashboards. |
| **PII** | Personally identifiable information: data that identifies a person (Aadhaar, PAN, phone...). |
| **Placeholder** | The token that replaces a PII value, like `[AADHAAR_1]`. |
| **Policy** | A named set of rules attached to keys: PII mode and types, banned answer phrases, cache settings, allowed models, rate limits, whether to store content. |
| **Provider** | A company or service that runs the model: Gemini, Groq, or the in-process simulated provider. |
| **Rate limit** | A cap on requests or tokens per minute per key. |
| **Redaction / restore** | Replacing PII with placeholders / putting the original values back. |
| **Scope** | Everything about a request except the final user message: model, system prompt, history, output parameters. Semantic matches are only searched within the same scope. |
| **Semantic cache** | A cache that matches by meaning (embedding similarity), not exact text. |
| **SSE (Server-Sent Events)** | A simple HTTP format for streaming: lines starting with `data:` sent over one long response. |
| **Simulated provider** | A fake in-process model with realistic latency, used for the demo and load tests so no quota is spent. |
| **Streaming** | Sending the answer piece by piece as it is generated. |
| **Tenant** | An organization using Prahari. Keys, policies, users, logs and cache entries all belong to one tenant. |
| **Token** | A word piece that models read and write; providers charge per token. |
| **TTL (time to live)** | How long a cache entry stays valid (24 h by default). |
| **VIEWER / ADMIN / OWNER** | Dashboard roles. VIEWER can only read; ADMIN and OWNER can change keys, budgets and policies. |
