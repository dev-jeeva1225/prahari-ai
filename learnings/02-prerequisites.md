# 02 · Prerequisites: every concept and every tool, from zero

> This file has two parts.
>
> - **Part A: foundational concepts.** The ideas behind Prahari (HTTP, LLMs, embeddings,
>   caching, PII, security, rate limits, concurrency, resilience, databases, observability,
>   frameworks, frontend, deployment, testing), in an order where each builds on the previous.
>   Each ends with **Why it matters in Prahari**, pointing at the real file that uses it.
> - **Part B: the technology stack.** One section per tool that really appears in this
>   repository, each explained from zero up to exactly how far Prahari uses it, with commands,
>   pitfalls and self-check questions.
>
> Paths are relative to the repository root. Backend Java files live under
> `backend/src/main/java/ai/prahari/`, shortened below to `…/prahari/`. If a section is
> familiar, skim its "Why it matters" or "How Prahari uses it" part and move on.

## Contents

**Part A: foundational concepts**

- [A1. The web: HTTP, REST, JSON, status codes, headers](#a1-the-web-http-rest-json-status-codes-headers)
- [A2. Client–server, reverse proxy, API gateway](#a2-clientserver-reverse-proxy-api-gateway)
- [A3. LLMs, tokens, the chat completions API, streaming with SSE](#a3-llms-tokens-the-chat-completions-api-streaming-with-sse)
- [A4. Embeddings, cosine similarity, vector databases, pgvector, HNSW](#a4-embeddings-cosine-similarity-vector-databases-pgvector-hnsw)
- [A5. Caching: exact vs semantic, TTL, key design, poisoning](#a5-caching-exact-vs-semantic-ttl-key-design-poisoning)
- [A6. PII, regular expressions, checksums, redaction vs tokenization](#a6-pii-regular-expressions-checksums-redaction-vs-tokenization)
- [A7. Security: authn vs authz, API keys, hashing, JWT, cookies, CSRF, CORS](#a7-security-authn-vs-authz-api-keys-hashing-jwt-cookies-csrf-cors)
- [A8. Rate limiting and budgets](#a8-rate-limiting-and-budgets)
- [A9. Concurrency: threads, virtual threads, atomic updates, transactions, races](#a9-concurrency-threads-virtual-threads-atomic-updates-transactions-races)
- [A10. Resilience: timeouts, retries, idempotency, circuit breakers, failover, back-pressure](#a10-resilience-timeouts-retries-idempotency-circuit-breakers-failover-back-pressure)
- [A11. Databases: SQL, indexes, migrations, connection pools](#a11-databases-sql-indexes-migrations-connection-pools)
- [A12. Observability: logs, metrics, request IDs, health probes](#a12-observability-logs-metrics-request-ids-health-probes)
- [A13. Spring Boot essentials and Java 21 records](#a13-spring-boot-essentials-and-java-21-records)
- [A14. Frontend: React SPA, TanStack Query, Zod](#a14-frontend-react-spa-tanstack-query-zod)
- [A15. Docker, cloud deploy, environment variables and secrets](#a15-docker-cloud-deploy-environment-variables-and-secrets)
- [A16. Testing: the pyramid, Testcontainers, evals, load tests](#a16-testing-the-pyramid-testcontainers-evals-load-tests)

**Part B: the technology stack**

- [B0. Summary table](#b0-summary-table) (links to every tool, B1 to B54)

**Wrap-up**

- [Suggested learning path](#suggested-learning-path)
- [Self-check questions](#self-check-questions)

---

# Part A: foundational concepts

## A1. The web: HTTP, REST, JSON, status codes, headers

**HTTP** (HyperText Transfer Protocol) is how programs talk over the web. A **client** sends a
**request**; a **server** sends back a **response**.

A request has:

- a **method**: `GET` (read), `POST` (create or act), `PUT` (replace), `DELETE` (remove);
- a **path**: `/v1/chat/completions`;
- **headers**: key–value metadata, such as `Authorization: Bearer pk_live_...` or
  `Content-Type: application/json`;
- an optional **body**: the data, usually JSON.

A response has a **status code**, headers and a body.

**JSON** (JavaScript Object Notation) is a text format for data:
`{"model": "prahari/fast", "messages": [{"role": "user", "content": "Hi"}]}`. Objects use `{}`,
lists use `[]`.

**REST** (Representational State Transfer) is a style of API design: URLs name resources
(`/api/v1/keys/{id}`), methods say what to do with them (`POST /api/v1/keys/{id}/revoke`).

**Status codes** you will meet in Prahari:

| Code | Meaning | Prahari example |
|---|---|---|
| 200 | OK | A normal answer |
| 201 | Created | A new API key |
| 204 | No content | Logout |
| 400 | Bad request | `messages` missing, `n` is not 1 |
| 401 | Unauthorized (really "unauthenticated") | Missing or wrong API key |
| 403 | Forbidden | `BLOCK` policy found PII; a viewer tried to write |
| 404 | Not found | Unknown model alias |
| 409 | Conflict | Rotating a revoked key |
| 413 | Payload too large | Body over 1 MiB |
| 429 | Too many requests | Rate limit or budget exhausted |
| 499 | Client closed request (a non-standard code from nginx) | Logged when a streaming caller disconnects |
| 500 | Internal error | An unexpected bug |
| 502 / 503 | Bad gateway / service unavailable | Providers failed |

**Headers that matter here:** `Authorization` (credentials), `Content-Type` (body format),
`Retry-After` (seconds to wait), `Set-Cookie` / `Cookie` (browser sessions),
`X-Forwarded-For` (client IP added by proxies), and Prahari's own `x-prahari-*` headers.

**Why it matters in Prahari:** the gateway is an HTTP API. The OpenAI-shaped endpoint is in
`…/prahari/gateway/web/ChatCompletionsController.java`; error codes and `Retry-After` come from
`…/prahari/common/GatewayException.java` and `…/prahari/gateway/web/GatewayExceptionHandler.java`.

### Key takeaways

- Requests and responses are method + path + headers + body, and status + headers + body.
- Status codes tell the client what went wrong without parsing text.

---

## A2. Client–server, reverse proxy, API gateway

In **client–server** design, many clients call one service. A **reverse proxy** is a server
that receives requests on behalf of other servers and forwards them (nginx, Vercel rewrites).
The client does not know the real server behind it.

An **API gateway** is a reverse proxy that also applies shared rules to every call:
authentication, rate limits, logging, routing. Doing these once at the gateway is cheaper and
more consistent than asking every team to build them.

```mermaid
flowchart LR
  C1["App A"] --> GW["API gateway<br/>auth, limits, logs"]
  C2["App B"] --> GW
  GW --> S1["Service 1"]
  GW --> S2["Service 2"]
```

An **LLM gateway** is an API gateway specialised for model providers: it understands the
request body (prompts), so it can cache answers, mask personal data and count tokens.

**Why it matters in Prahari:** Prahari *is* an LLM gateway. Two reverse proxies also appear in
deployment: Vercel rewrites `/api/*` and `/v1/*` to the backend (`frontend/vercel.json`), and
nginx does the same in the local container setup (`deploy/nginx.conf`). Because of this, the
backend must not trust the client's `X-Forwarded-For` blindly (`…/prahari/common/ClientIpResolver.java`).
It counts a fixed number of trusted proxy hops from the right (default 1). Production uses 4:
behind the Vercel rewrite the header reads client, Vercel, Cloudflare, Render.

### Key takeaways

- A gateway centralises cross-cutting rules.
- A gateway that reads the body can do things a plain proxy cannot.

---

## A3. LLMs, tokens, the chat completions API, streaming with SSE

### LLMs and tokens

A **large language model** (LLM) predicts text. You send it a conversation; it returns the
next message. Models read and write **tokens**, which are word pieces. English text averages
about 4 characters per token. Providers charge per token, separately for **prompt** (input)
and **completion** (output) tokens, usually quoted as US dollars per million tokens.

### The chat completions API

OpenAI's `POST /v1/chat/completions` has become a de facto standard. Many providers (Gemini's
OpenAI-compatible endpoint, Groq, Ollama) accept the same shape.

```json
{
  "model": "prahari/fast",
  "messages": [
    {"role": "system", "content": "You are PaySetu's support assistant."},
    {"role": "user", "content": "How do I reset my UPI PIN?"}
  ],
  "temperature": 0.2,
  "max_tokens": 400
}
```

- `role` is `system` (instructions), `user`, `assistant` (earlier model answers) or `tool`.
- `temperature` controls randomness. 0 is nearly deterministic; higher values vary more.
- `max_tokens` caps the answer length.
- `n` asks for several alternative answers.
- `tools` lets the model ask your app to call functions; the model then replies with
  `tool_calls`, each with a JSON string of `arguments`.

The response:

```json
{"id":"chatcmpl-...","object":"chat.completion","model":"sim-primary",
 "choices":[{"index":0,"message":{"role":"assistant","content":"..."},"finish_reason":"stop"}],
 "usage":{"prompt_tokens":25,"completion_tokens":40,"total_tokens":65}}
```

`finish_reason` is `stop` when the model finished naturally, `length` when it hit
`max_tokens`, `tool_calls` when it wants a tool.

Errors use an **error envelope**:
`{"error": {"message": "...", "type": "...", "param": null, "code": "..."}}`.

### Streaming with SSE

Long answers take seconds. **Streaming** sends the answer piece by piece. OpenAI uses
**Server-Sent Events (SSE)**: one HTTP response with `Content-Type: text/event-stream` that
stays open, carrying lines like:

```text
data: {"choices":[{"index":0,"delta":{"content":"Hel"}}]}

data: {"choices":[{"index":0,"delta":{"content":"lo"}}]}

data: [DONE]
```

Each event is `data: <payload>` followed by a blank line. Lines starting with `:` are comments
(used as keep-alives). SSE is one-way (server to client) and works over plain HTTP. The
browser has a built-in `EventSource` API for it.

Once the server has sent the status line and headers, the response is **committed**: it can
no longer change the status code. Any later error must be sent inside the stream.

**Why it matters in Prahari:** the gateway forwards OpenAI-shaped bodies almost unchanged
(`…/prahari/provider/OpenAiCompatibleProvider.java`), estimates tokens with the 4-characters
rule when usage is missing (`…/prahari/provider/Usage.java`), writes SSE in
`…/prahari/gateway/web/ServletStreamSink.java`, and handles the "committed response" rule in
`GatewayService.handle` (`ctx.committed`). The dashboard's live feed is also SSE
(`…/prahari/observability/LiveEvents.java`, `frontend/src/hooks/useLiveEvents.ts`).

### Key takeaways

- Cost is per token; Prahari estimates tokens when a provider does not report them.
- After the first streamed byte, errors can only travel inside the stream.

---

## A4. Embeddings, cosine similarity, vector databases, pgvector, HNSW

### Embeddings

An **embedding model** turns text into a fixed-length list of numbers (a **vector**) such
that texts with similar meaning get vectors that point in similar directions. Prahari uses
**all-MiniLM-L6-v2**, a small model that outputs **384** numbers and accepts up to 128 tokens.
It runs locally through **ONNX Runtime** (ONNX = Open Neural Network Exchange, a portable model
format), so no text leaves the server and no quota is used.

### Cosine similarity

The **cosine similarity** of two vectors is the cosine of the angle between them:

```text
cos(a, b) = (a · b) / (|a| × |b|)
```

It is 1 for the same direction, 0 for unrelated, −1 for opposite. If vectors are normalised to
length 1, cosine similarity is just the dot product. pgvector's `<=>` operator returns
**cosine distance** = 1 − cosine similarity.

A vector of all zeros has no direction, so its cosine similarity is undefined (NaN). Prahari
checks for this (`ResponseCache.usable`).

### Vector databases, pgvector and HNSW

A **vector database** stores vectors and finds the nearest ones to a query vector.
**pgvector** is a PostgreSQL extension that adds a `vector(n)` column type and distance
operators, so vectors can live next to normal tables.

Comparing a query with every row is slow for many rows. **HNSW** (Hierarchical Navigable
Small World) is an index that builds a layered graph of neighbours; a search walks the graph
and finds *approximately* the nearest vectors quickly. "Approximate" means it can miss the true
nearest in rare cases, and filters in the `WHERE` clause are applied *after* the index picks
candidates. pgvector 0.8 added **iterative scans** that keep searching until enough rows pass
the filters.

**Why it matters in Prahari:** the semantic cache embeds the final user message
(`…/prahari/embedding/LocalOnnxEmbeddingProvider.java`), stores the vector in
`cache_entries.embedding vector(384)` with an HNSW cosine index
(`backend/src/main/resources/db/migration/V1__baseline.sql`), and finds neighbours with
`embedding <=> ?::vector` plus an iterative scan when available
(`…/prahari/cache/CacheRepository.findNearest`).

### Keyword search, BM25 and hybrid search

Embeddings find text with the same meaning, but they blur exact terms: an identifier such as
`insufficient_quota` and a near miss embed close together. Keyword search does the opposite.
**BM25** is the standard keyword ranking: a document scores higher when it contains the
question's words often (with diminishing returns), when those words are rare across all
documents (inverse document frequency, IDF), and when the document is short. A word found on
every page, such as "Prahari", adds almost nothing. **Apache Lucene** is the library behind
Elasticsearch; it implements BM25, stemming ("cached" matches "cache") and stop words.

**Hybrid search** runs both and merges the rankings. **Reciprocal rank fusion (RRF)** gives each
result `1 / (60 + rank)` from every list it appears in, so it needs no way to compare a BM25
score with a cosine similarity. Ask Prahari uses this over its documentation chunks
(`…/prahari/ask/DocsSearch`). It is measured with **Hit@k** (share of questions with a relevant
result in the top k) and **MRR** (mean of 1 / rank of the first relevant result).

### Key takeaways

- Similar meaning → similar vectors → high cosine similarity.
- High similarity does not mean same details. "₹500" and "₹5000" embed almost identically.
- Keywords (BM25) catch exact terms, embeddings catch paraphrases; hybrid search uses both.

---

## A5. Caching: exact vs semantic, TTL, key design, poisoning

A **cache** stores the result of expensive work so the next identical request is cheap.

- **Exact cache:** compute a **key** from the request (usually a hash) and look it up. A
  **hash** function such as **SHA-256** maps any input to a fixed-size fingerprint; the same
  input always gives the same hash.
- **Semantic cache:** look up by meaning, using embeddings. It catches paraphrases but can
  return a wrong answer for a near-duplicate with different details.
- **TTL (time to live):** how long an entry is valid. After that it is ignored and later
  deleted.
- **Cache key design:** the key must include *everything that changes the answer* and nothing
  that does not. Too little → wrong answers (two different requests share an entry). Too much
  → few hits.
- **Cache poisoning:** an attacker or a bug gets a wrong or harmful answer stored, and others
  receive it. Defences: scope entries per tenant, include context in the key, and do not cache
  requests whose answers vary or depend on live data.
- **Hit rate:** the share of requests served from cache.

**Why it matters in Prahari:** `…/prahari/cache/CacheKeys.java` splits the key into a **scope**
(model, system prompt, history, output parameters) and the final user message;
`…/prahari/cache/ResponseCache.java` does exact then semantic lookup;
`…/prahari/cache/EntityFingerprint.java` and `…/prahari/cache/ContentGuard.java` stop
near-duplicates; TTL comes from the policy (`cache_ttl_seconds`), and
`…/prahari/observability/MaintenanceJobs.java` deletes expired rows. Entries are scoped by
tenant, and requests with tools, high temperature, `n > 1`, `logprobs` or images are bypassed.

### Key takeaways

- A cache key must capture everything that changes the answer.
- Semantic caching trades a few wrong-answer risks for more hits; Prahari adds guards to cut that risk.

---

## A6. PII, regular expressions, checksums, redaction vs tokenization

**PII** (personally identifiable information) is data that identifies a person. Indian
examples:

| Type | Shape |
|---|---|
| Aadhaar | 12 digits, first digit 2–9, often written `XXXX XXXX XXXX`. A Virtual ID (VID) is a 16-digit stand-in that can be used instead |
| PAN (Permanent Account Number) | 5 letters, 4 digits, 1 letter; the 4th letter is the holder type (P person, C company...) |
| GSTIN (GST Identification Number) | 15 characters that embed a PAN, ending in a check character |
| Card number | 13–19 digits |
| UPI ID | `handle@bank`, like `ravi.kumar@okaxis` |
| IFSC (Indian Financial System Code) | 4 letters, `0`, 6 letters or digits |
| Mobile number | 10 digits starting 6–9, optionally `+91` or `0` |

India's **DPDP Act** (Digital Personal Data Protection Act, 2023) is the privacy law that makes
leaking this data a compliance problem.

### Regular expressions

A **regular expression** (regex) describes a text pattern. `[2-9]\d{3}[ -]?\d{4}[ -]?\d{4}`
means "a digit 2–9, three digits, optional space or hyphen, four digits...". **Lookarounds**
check context without consuming it: `(?<!\d)` means "not preceded by a digit", so the pattern
does not match inside a longer number.

### Checksums

A regex alone matches many random numbers. A **checksum** is a digit computed from the others;
real identifiers carry a valid one, most random numbers do not.

- **Verhoeff** (used by Aadhaar) works over the dihedral group D5 with three lookup tables. It
  catches every single-digit error and every swap of adjacent digits.
- **Luhn** (used by payment cards): from the right, double every second digit, subtract 9 from
  results above 9, sum everything; valid if the sum is divisible by 10.
- **Mod-36** (used by GSTIN): map each of the first 14 characters to 0–35, multiply by
  alternating weights 1 and 2, add each product's quotient and remainder by 36, and derive the
  check character from the total.

### Redaction vs tokenization

- **Redaction** removes or masks data, often irreversibly (`XXXX`).
- **Tokenization** replaces data with a reversible stand-in (a **token** or placeholder) and
  keeps a mapping so the original can be restored later.

Prahari does reversible tokenization *per request*: `[AADHAAR_1]` maps back to the value, but
the mapping exists only in memory for that request. (The code calls it redaction and restore.)

**Why it matters in Prahari:** patterns are in `…/prahari/pii/PiiDetector.java`, checksums in
`…/prahari/pii/Checksums.java`, the per-request placeholder map in
`…/prahari/pii/RedactionSession.java`, and streaming restore in
`…/prahari/pii/StreamingRestorer.java`. The PII eval (`evals/results/pii-eval.md`) measured 100%
precision and recall on 770 synthetic entities and 0 false detections on 160 look-alikes, and
100% precision and 96.8% recall on a small hand-written held-out set for accounts and addresses.

### Names and NER (named-entity recognition)

Names have no shape and no checksum: "Ravi" is a name, "Gandhi Nagar" a place, "Tata" a brand.
**NER** models label each word with an entity type. They are **token classifiers**: the text is
split into **sub-tokens** ("Balasubramaniam" becomes "Ba", "##la", ...), and the model gives each
one a label in the **BIO** scheme: `B-PER` (begins a person name), `I-PER` (inside one), `O`
(outside any entity), plus the same for places, organisations and other things.

Prahari's opt-in name detector (ADR-0015) runs distilbert-NER, a 66 MB **int8** model (weights
stored as 8-bit integers instead of 32-bit floats: four times smaller, slightly less accurate),
on ONNX Runtime. A model reads at most 512 tokens at once, so long text is scanned in pieces.
It is off by default because it costs about 110 MB of memory and about 0.4 s per message on
the free server. **Fail closed** means that when the model cannot answer, the request is refused
rather than sent with names unmasked.

**Why it matters in Prahari:** the model is in `…/prahari/pii/OnnxNameModel.java`, the clean-up
rules in `…/prahari/pii/NameSpans.java`. The name eval (`evals/results/names-eval.md`) found 28
of 31 names on a hand-written held-out set, with one false detection.

### Key takeaways

- Regex finds the shape; checksums reject look-alikes.
- Reversible placeholders let the model reason about "the Aadhaar" without seeing it.
- Names need a model; Prahari's is opt-in because of its memory and latency cost.

---

## A7. Security: authn vs authz, API keys, hashing, JWT, cookies, CSRF, CORS

### Authentication vs authorization

- **Authentication** (authn): *who are you?* Proven by a key, password or session.
- **Authorization** (authz): *what may you do?* Decided by roles and policies.

### API keys and hashing with a pepper (HMAC)

An **API key** is a long random secret a program sends on every request. The server must not
store it in plain text: if the database leaks, keys would leak.

- Passwords are stored with slow hashes (**BCrypt**) because humans pick guessable passwords.
- Long random keys can use a fast hash, because guessing is hopeless.
- **HMAC** (Hash-based Message Authentication Code) is a hash keyed with a secret. With a
  server-side secret called a **pepper**, a stolen database alone is not enough to test
  guesses.
- Comparing hashes must take the same time whether they match early or late
  (**constant-time comparison**), so timing does not leak information.

### Sessions, JWT and cookies

A **JWT** (JSON Web Token) is a signed JSON payload: `header.payload.signature`. The server can
verify the signature without a database lookup. It is **stateless**, so revoking one before it
expires needs extra server state, such as a version number stored per user.

A **cookie** is data the browser stores and sends back automatically. Flags:
`HttpOnly` (JavaScript cannot read it, which limits damage from XSS = cross-site scripting),
`Secure` (HTTPS only), `SameSite=Strict` (not sent on requests started by other sites).

### CSRF

**CSRF** (Cross-Site Request Forgery): because the browser sends cookies automatically, another
site could make the user's browser submit a form to your API. A common defence for single-page
apps: the server puts a random **CSRF token** in a readable cookie (`XSRF-TOKEN`); your
JavaScript copies it into a header (`X-XSRF-TOKEN`); the server checks they match. Another site
cannot read your cookie, so it cannot set the header.

### CORS

**CORS** (Cross-Origin Resource Sharing) is the browser rule that blocks a page on one
**origin** (scheme + host + port) from reading responses from another origin unless the server
allows it. Serving the frontend and API from the **same origin** avoids CORS entirely.

**Why it matters in Prahari:** API keys are issued and verified in
`…/prahari/tenancy/ApiKeyService.java` (HMAC-SHA-256 with a pepper, prefix lookup,
`MessageDigest.isEqual`). Dashboard sessions are JWTs in an `HttpOnly`, `SameSite=Strict`
cookie (`…/prahari/admin/auth/JwtService.java`, `AuthController.java`), revocable through a
`token_version` column (`UserSessions.java`, `V4__security_hardening.sql`). CSRF uses Spring
Security's SPA mode (`SecurityConfig.java`) and the frontend echoes the token
(`frontend/src/lib/api.ts`). Vercel rewrites make everything same-origin, so there is no CORS
configuration (ADR-0010). Roles `OWNER`, `ADMIN`, `VIEWER` are checked with `@PreAuthorize`.

### Key takeaways

- Keys: random, HMAC-hashed, compared in constant time, shown once.
- Browser sessions: HttpOnly cookie plus CSRF token; same origin removes CORS.

---

## A8. Rate limiting and budgets

**Rate limiting** caps how fast a client may call. The **token bucket** algorithm:

- A bucket holds up to `capacity` tokens and refills at a constant `rate`.
- Each request takes `cost` tokens. If enough are available, allow and subtract; otherwise
  reject and say how long until enough tokens exist.
- Short bursts are allowed up to the capacity; the long-run rate is bounded.

```text
available = min(capacity, tokens + seconds_since_last_update × rate)
if available ≥ cost: tokens = available − cost; allow
else: reject, wait = (cost − available) / rate
```

A **budget** or **quota** caps total spend over a period (a day, a month). Unlike a rate limit,
it is about money, and the real cost is only known after the work is done. A common pattern
is **reserve then settle**, like a card **authorization hold**: hold an estimate first, then
replace it with the actual amount.

**Why it matters in Prahari:** `…/prahari/ratelimit/RateLimiter.java` implements the token
bucket in one SQL statement on the `rate_limit_buckets` table (`V2__rate_limit_buckets.sql`).
Each key has a requests-per-minute bucket (`rpm:<key>`) and a tokens-per-minute bucket
(`tpm:<key>`). Budgets in INR with reserve/settle/release are in
`…/prahari/budget/BudgetService.java`.

### Key takeaways

- Token buckets allow bursts but cap the average rate.
- Budgets need a hold before the call because cost is unknown until after it.

---

## A9. Concurrency: threads, virtual threads, atomic updates, transactions, races

**Concurrency** means many things in progress at once. A web server handles many requests at
the same time.

- A **platform thread** is an operating-system thread. Each one reserves memory for its stack,
  so a server can run only a few thousand.
- A **virtual thread** (Java 21) is a lightweight thread managed by the JVM. When it blocks on
  I/O (a database query, an HTTP call), the JVM **unmounts** it from its carrier OS thread, so
  millions can exist. You write simple blocking code and still handle many concurrent requests.
- **Pinning:** a virtual thread inside native code (JNI) or, in Java 21, inside a
  `synchronized` block cannot unmount, so it holds its carrier thread.

A **race condition** is a bug where the result depends on timing. Classic example:

```text
Request A reads spent = 40       Request B reads spent = 40
A checks 40 + 10 ≤ 50: OK        B checks 40 + 10 ≤ 50: OK
A writes spent = 50              B writes spent = 50   ← one charge lost, limit passed
```

Fixes:

- **Atomic conditional update**: do the check and the write in one SQL statement
  (`UPDATE ... SET x = x + 10 WHERE x + 10 <= 50`). The database locks the row for the
  statement, so competing updates run one after the other.
- **Transaction**: a group of statements that succeed or fail together (**ACID**: atomic,
  consistent, isolated, durable). If one step fails, everything rolls back.
- **Compare-and-set** in memory: `AtomicBoolean.compareAndSet(false, true)` changes a value
  only if it still has the expected old value.

**Why it matters in Prahari:** virtual threads are enabled in `application.yml`
(`spring.threads.virtual.enabled: true`, ADR-0001). Budget holds use one conditional `UPDATE`
inside a `@Transactional` method (`BudgetService.holdOn`), and rate limits one
`INSERT ... ON CONFLICT DO UPDATE ... WHERE` statement. `ConcurrencyIntegrationTest` fires
parallel requests to prove no overspend. ONNX inference is native code, so
`LocalOnnxEmbeddingProvider` runs it on a small pool of platform threads to avoid pinning.

### Key takeaways

- Virtual threads make blocking code scale for I/O-heavy work.
- Check-then-write must be one atomic step, or concurrent requests break limits.

---

## A10. Resilience: timeouts, retries, idempotency, circuit breakers, failover, back-pressure

- **Timeout:** stop waiting after a limit. Without one, a stuck provider holds resources
  forever. Streams need an *idle* timeout (gap between chunks) and a *total* limit too.
- **Retry:** try again after a failure. Only retry **transient** failures (timeouts, 429,
  5xx); retrying a `400 Bad Request` gives the same answer.
- **Idempotency:** an operation is idempotent if doing it twice has the same effect as once.
  A `GET` is; "charge ₹10" is not. Retries are safe only for idempotent work, or when the first
  attempt certainly did nothing.
- **Circuit breaker:** after many failures, stop calling a dependency for a while ("open"),
  then let a few trial calls through ("half-open"); close again if they succeed.

```mermaid
stateDiagram-v2
  [*] --> Closed
  Closed --> Open: failure rate over threshold
  Open --> HalfOpen: wait time passed
  HalfOpen --> Closed: trial calls succeed
  HalfOpen --> Open: trial calls fail
```

- **Failover / fallback:** send the work to a backup when the primary fails.
- **Back-pressure:** when a consumer cannot keep up, signal or limit the producer instead of
  letting queues grow without bound. A **bounded queue** that drops and counts overflow is a
  simple form.

**Why it matters in Prahari:** `…/prahari/provider/ProviderException.java` classifies errors as
retryable or not; `…/prahari/provider/RoutingService.java` walks the fallback chain with one
Resilience4j circuit breaker per provider; `OpenAiCompatibleProvider` bounds every wait (60 s
call, 30 s stream idle, 5 min stream total, 3 s connect). Request logs and live events use
bounded queues (`RequestLogWriter`, `LiveEvents`). Budget settle must not run twice for the
same reservation, so the code deletes the reservation row first and charges only once.

### Key takeaways

- Retry only what is transient; fail fast on caller errors.
- Bounded queues turn overload into measurable drops instead of slowdowns.

---

## A11. Databases: SQL, indexes, migrations, connection pools

- **SQL** (Structured Query Language) reads and writes relational tables.
  `INSERT ... ON CONFLICT ... DO UPDATE` is PostgreSQL's **upsert**: insert, or update if a row
  with the same unique key exists. `RETURNING` returns the affected rows, so you know whether
  the update matched.
- An **index** is a data structure (usually a B-tree) that makes lookups by some columns fast.
  A **unique index** also forbids duplicates. HNSW (§A4) is an index for vectors.
- `JSONB` stores JSON in binary form; `TEXT[]` and `UUID[]` are arrays; `NUMERIC(16,6)` is an
  exact decimal with 6 places, good for money.
- A **migration** is a versioned script that changes the schema. **Flyway** runs
  `V1__...sql`, `V2__...sql` in order and records which ran. Applied migrations are never
  edited; a change is a new file.
- A **connection pool** (HikariCP) keeps a few database connections open and lends them out,
  because opening one per request is slow. Its size limits how many queries run at once.
- **UUIDv7** is a 128-bit ID whose first bits are a timestamp, so new IDs sort by time and
  index well.

**Why it matters in Prahari:** all SQL is explicit through Spring's `JdbcClient` (no JPA/ORM).
Migrations are in `backend/src/main/resources/db/migration/V1__baseline.sql` to
`V9__cache_guard_reset.sql`. The pool size is `DB_POOL_SIZE` (default 10, 5 on Render).
IDs come from `…/prahari/common/Ids.java`.

### Key takeaways

- Upserts with `WHERE` and `RETURNING` give atomic check-and-act.
- Migrations make schema history reproducible.

---

## A12. Observability: logs, metrics, request IDs, health probes

**Observability** is being able to tell what a running system is doing.

- **Logs:** text records of events. **Structured logs** (JSON) are machine-searchable.
  Never log secrets or personal data.
- **Metrics:** numbers over time: counters (`requests_total`), gauges (`queue_size`),
  timers and histograms (latency). **Prometheus** scrapes them from an HTTP endpoint.
  **Percentiles**: p50 is the median, p95 means 95% of requests were faster.
- **Tracing ID / request ID:** one ID attached to every log line and response for a request,
  so you can follow it. The **MDC** (Mapped Diagnostic Context) puts it into every log line on
  that thread.
- **Health probes:** **liveness** ("is the process alive? restart if not") and **readiness**
  ("can it serve traffic now? stop routing if not"). Liveness should not depend on the
  database, or a database blip causes restart loops.

**Why it matters in Prahari:** `GatewayService.finish` records Micrometer metrics such as
`prahari_requests_total` and `prahari_stage_duration_ms`, exposed at `/actuator/prometheus` on
the internal port 9091. The request ID is created in `ChatCompletionsController` (`req_` +
UUIDv7 hex), put in the MDC and returned as `x-prahari-request-id`. `/livez` and `/readyz` are
configured in `application.yml`; readiness includes the database, and Render's health check
uses `/livez` (`deploy/render.yaml`). Every request also gets a database log row with per-stage
timings (`RequestLogWriter`).

### Key takeaways

- Metrics show trends; logs and request IDs explain single requests.
- Liveness must not depend on external systems.

---

## A13. Spring Boot essentials and Java 21 records

**Spring Boot** is a Java framework that wires an application together.

- **Dependency injection (DI):** classes declare what they need in their constructor; Spring
  creates and passes the objects. You never call `new GatewayService(...)` yourself.
- **Bean:** an object Spring manages. Classes annotated `@Service`, `@Component`,
  `@Repository`, `@RestController` or `@Configuration` become beans; `@Bean` methods create
  more.
- **Controller:** `@RestController` classes map HTTP routes to methods
  (`@PostMapping("/v1/chat/completions")`). `@RestControllerAdvice` with `@ExceptionHandler`
  turns exceptions into HTTP responses.
- **Filter:** code that runs before controllers for every request, like reading the session
  cookie. Spring Security is a chain of filters.
- **Configuration properties:** `@ConfigurationProperties(prefix = "prahari")` binds YAML
  keys and environment variables to a typed object.
- **Lifecycle:** `ApplicationRunner` runs once after start-up; `@Scheduled` runs a method
  periodically; `SmartLifecycle` beans start and stop in **phases** (higher phase stops first),
  which controls shutdown order.
- **`@Transactional`:** runs a method inside a database transaction.
- **`@PreAuthorize("hasAnyRole('OWNER','ADMIN')")`:** checks the caller's role before a method.
- **RFC 9457 Problem Details:** a standard JSON error shape for HTTP APIs
  (`type`, `title`, `status`, `detail`), served as `application/problem+json`.

**Java 21 records** are compact immutable data classes:

```java
public record Usage(int promptTokens, int completionTokens, boolean estimated) { }
```

The compiler generates the constructor, accessors (`usage.promptTokens()`), `equals`,
`hashCode` and `toString`. Prahari uses records for almost all data: `Policy`,
`ApiKeyPrincipal`, `Attempt`, `RequestLogEntry`, `PrahariProperties`.

Other modern Java features you will see: `switch` expressions (`return switch (m) { case ALLOW -> 0; ... }`),
pattern matching in `instanceof` (`if (node instanceof ObjectNode c)`), text blocks
(`"""` multi-line SQL), and `Thread.ofVirtual()`.

**Why it matters in Prahari:** the app entry point is `…/prahari/PrahariGatewayApplication.java`
(`@EnableScheduling`, `@EnableConfigurationProperties`). Configuration is
`…/prahari/common/PrahariProperties.java`. Security filters are in
`…/prahari/admin/auth/SecurityConfig.java` and `SessionCookieFilter.java`. Shutdown ordering
uses `SmartLifecycle` phases in `RequestLogWriter` and `LiveEvents`. JSON uses **Jackson 3**
(package `tools.jackson.*`).

### Key takeaways

- Spring builds the object graph; you write constructors and annotations.
- Records keep data classes short and immutable.

---

## A14. Frontend: React SPA, TanStack Query, Zod

- **SPA** (single-page application): the browser loads one HTML page and JavaScript draws every
  screen; navigation does not reload the page. **React** builds UIs from components, functions
  that return markup from state. **React Router** maps URLs to components. **Vite** is the dev
  server and bundler. **TypeScript** adds static types to JavaScript. **Tailwind CSS** styles with
  utility classes.
- **Lazy loading / code splitting:** load a page's code only when it is first visited.
- **TanStack Query** (React Query) manages server data: it fetches, caches by a **query key**,
  refetches, and retries. **Mutations** change server data; after one, you **invalidate** the
  related queries so they refetch.
- **Zod** validates data at runtime against a schema and infers TypeScript types from it. The
  server could change its response shape; Zod makes that fail loudly instead of rendering
  garbage.

**Why it matters in Prahari:** routes are in `frontend/src/router.tsx`, lazy pages in
`frontend/src/lazyPages.ts`, every API call goes through `frontend/src/lib/api.ts`, every
response is parsed with schemas in `frontend/src/lib/schemas.ts`, and the live feed is
`frontend/src/hooks/useLiveEvents.ts`. The PaySetu chatbot (`examples/paysetu-support/`) is also
React and uses Zod on its server to validate the conversation.

### Key takeaways

- TanStack Query owns server state; components stay simple.
- Validate every response at the boundary with Zod.

---

## A15. Docker, cloud deploy, environment variables and secrets

(Hands-on deployment steps: [`docs/DEPLOYMENT.md`](../docs/DEPLOYMENT.md).)

- A **container** packages an app with everything it needs to run; **Docker** builds images
  from a `Dockerfile` and runs them. A **multi-stage build** compiles in one image and copies
  only the result into a small runtime image.
- **docker compose** starts several containers together (database, backend, frontend).
- **Cloud platforms used here (all have free tiers):**
  - **Vercel** hosts static frontends and small serverless **functions**, and can **rewrite**
    paths to another backend.
  - **Render** runs a Docker container as a web service. The free plan has 512 MB of RAM and
    **sleeps after 15 minutes idle**; the next request waits for a cold start.
  - **Neon** is serverless PostgreSQL with pgvector; it scales to zero when idle and has
    limited storage (1 GB on the free plan, per the README).
- **Environment variables** pass configuration to a process without changing code
  (`SPRING_DATASOURCE_URL=...`). **Secrets** (passwords, API keys, signing keys) must come only
  from environment variables or a secret store, never from the repository.
- **JVM memory:** the heap is only part of a Java process's memory; native libraries (like
  ONNX Runtime), thread stacks and metaspace add more. In a 512 MB container, the heap must
  leave room for them.

**Why it matters in Prahari:** the backend image is built by `backend/Dockerfile` (build, model
download with checksum, runtime) with JVM flags tuned for 512 MB. Local stacks use
`deploy/docker-compose.yml`. Render config is `deploy/render.yaml`; Vercel config is
`frontend/vercel.json` and `examples/paysetu-support/vercel.json`. `…/prahari/common/SecretsCheck.java`
refuses to start a production instance with missing, short, reused or default secrets.

### Key takeaways

- Free tiers shape the design: small memory, sleeping instances, one database.
- Secrets live in the environment; the app checks them at start-up.

---

## A16. Testing: the pyramid, Testcontainers, evals, load tests

The **testing pyramid**: many fast **unit tests** (one class, no I/O), fewer **integration
tests** (several parts plus a real database), and a few **end-to-end** checks.

- **Testcontainers** starts real dependencies (here `pgvector/pgvector:pg16`) in Docker during
  tests, so integration tests use real PostgreSQL, not a fake.
- **WireMock** fakes an HTTP server, to test how a client handles errors and slow responses.
- **Property-based testing** (jqwik) generates many random inputs and checks a property holds
  for all of them.
- **ArchUnit** tests code structure ("the `pii` package must not depend on Spring").
- **Evals** measure *quality* on labelled datasets: precision (of what was flagged, how much
  was right), recall (of what should be flagged, how much was found), false-hit rate.
- **Load tests** (**k6**) send many concurrent requests and report throughput and latency
  percentiles.
- **Coverage** (JaCoCo) reports which lines the tests executed.

**Why it matters in Prahari:** tests live in `backend/src/test/java/ai/prahari/`. Integration
tests extend `integration/IntegrationTestBase`; evals are `evals/CacheEvalTest`,
`evals/PiiEvalTest`, `evals/NameEvalTest` and `evals/AskEvalTest` (run with `PRAHARI_EVALS=true`); the load test is `loadtest/gateway.js` with
results in `loadtest/results/local-2026-12-10.md`. The suite has 826 backend (300 are
randomised repeats of the streaming output-guard tests), 86 frontend and 40 chatbot tests plus
5 eval suites, and 93.9% line coverage of the core packages (92.3% overall).

### Key takeaways

- Unit tests for logic, integration tests for SQL and wiring, evals for quality, load tests for speed.
- Measured numbers come only from committed results files.

---

---

# Part B: the technology stack, one tool at a time

Part A taught ideas. Part B teaches the **tools** that put those ideas into code. Every tool
listed here really appears in the repository: it was checked against `backend/pom.xml`,
`frontend/package.json`, `examples/paysetu-support/package.json`, `.github/`, `deploy/` and the
source code. Each section uses the same template:

1. **What it is** (with an analogy)
2. **Why it exists**
3. **Core concepts** (with tiny examples)
4. **How Prahari uses it** (real paths; also what we do *not* use)
5. **Commands and config you will touch**
6. **Pitfalls and self-check**
7. **Learn more** (official documentation names)

Read the sections for the part of the code you are about to work on. You do not need to read
Part B front to back.

## B0. Summary table

| Technology | Role in Prahari | Section |
|---|---|---|
| Git | Version history, branches | [B1](#b1-git) |
| GitHub (PRs, protected `main`) | Code hosting, review, squash merges | [B2](#b2-github-pull-requests-and-protected-main) |
| GitHub Actions | CI: build, test, lint, image build, secret scan, keep-alive | [B3](#b3-github-actions-ci) |
| CodeQL | Static security analysis of Java and TypeScript | [B4](#b4-codeql) |
| Dependabot | Weekly dependency update PRs | [B5](#b5-dependabot) |
| gitleaks | Fails CI if a secret is committed | [B6](#b6-gitleaks) |
| Docker | Builds and runs the backend and frontend images | [B7](#b7-docker) |
| Docker Compose | Local Postgres, full stack, Prometheus and Grafana | [B8](#b8-docker-compose) |
| nginx | Serves the SPA and proxies the API in the local full stack | [B9](#b9-nginx) |
| Vercel | Hosts the dashboard and PaySetu; rewrites; PaySetu's serverless function | [B10](#b10-vercel) |
| Render | Runs the backend container (free plan) | [B11](#b11-render) |
| Neon | Hosted serverless PostgreSQL with pgvector | [B12](#b12-neon) |
| Java 21 | Backend language: records, switch, virtual threads, `HttpClient` | [B13](#b13-java-21) |
| Maven and the Maven Wrapper | Backend build, dependencies, test run | [B14](#b14-maven-and-the-maven-wrapper) |
| Spring Boot 4 | Application framework: DI, config, web MVC, scheduling, lifecycle | [B15](#b15-spring-boot-4) |
| Spring Boot Actuator | Health probes and metrics endpoint | [B16](#b16-spring-boot-actuator) |
| Spring Security | Filter chain, CSRF, cookie sessions, roles | [B17](#b17-spring-security) |
| Jackson 3 | JSON parsing and writing | [B18](#b18-jackson-3) |
| JdbcClient | Explicit SQL from Java | [B19](#b19-spring-jdbcclient) |
| PostgreSQL 16 | The only database | [B20](#b20-postgresql-16) |
| pgvector | Vector column, cosine distance, HNSW index | [B21](#b21-pgvector) |
| Flyway | Database migrations | [B22](#b22-flyway) |
| HikariCP | Database connection pool | [B23](#b23-hikaricp) |
| Caffeine | Short-lived in-memory caches | [B24](#b24-caffeine) |
| Resilience4j | Circuit breakers per provider | [B25](#b25-resilience4j-circuit-breaker) |
| ONNX Runtime, MiniLM, DJL tokenizer | Local embeddings for the semantic cache | [B26](#b26-onnx-runtime-minilm-and-the-tokenizer) |
| JWT with jjwt | Dashboard session tokens | [B27](#b27-jwt-with-jjwt) |
| BCrypt and HMAC-SHA-256 | Password hashes and API-key hashes | [B28](#b28-bcrypt-and-hmac-sha-256) |
| Server-Sent Events | Streaming completions and the live dashboard feed | [B29](#b29-server-sent-events-sse) |
| Micrometer, Prometheus, Grafana | Metrics, scraping, dashboards | [B30](#b30-micrometer-prometheus-and-grafana) |
| springdoc-openapi | Generated API docs | [B31](#b31-springdoc-openapi) |
| UUIDv7 (`uuid-creator`) | Time-ordered IDs | [B32](#b32-uuidv7-with-uuid-creator) |
| JUnit Jupiter 6, AssertJ, Mockito | Backend test framework and assertions | [B33](#b33-junit-5-assertj-and-mockito) |
| Testcontainers | Real Postgres in tests | [B34](#b34-testcontainers) |
| WireMock | Fake provider HTTP server in tests | [B35](#b35-wiremock) |
| ArchUnit | Architecture rules as tests | [B36](#b36-archunit) |
| jqwik | Property-based tests | [B37](#b37-jqwik) |
| JaCoCo | Code coverage | [B38](#b38-jacoco) |
| k6 | Load testing | [B39](#b39-k6) |
| Python | Eval dataset generators | [B40](#b40-python-for-eval-datasets) |
| Node.js and npm | JavaScript runtime and package manager | [B41](#b41-nodejs-and-npm) |
| TypeScript | Typed JavaScript for the dashboard and PaySetu | [B42](#b42-typescript) |
| React 19 | UI library | [B43](#b43-react-19) |
| Vite | Dev server, bundler, dev proxy | [B44](#b44-vite) |
| Tailwind CSS v4 (+ `cn`, CVA, Lucide, Geist) | Styling and icons | [B45](#b45-tailwind-css-v4-and-ui-helpers) |
| React Router | URL-to-page mapping | [B46](#b46-react-router) |
| TanStack Query | Server-state fetching and caching | [B47](#b47-tanstack-query) |
| Zod | Runtime validation of API responses and requests | [B48](#b48-zod) |
| Recharts | Time-series chart | [B49](#b49-recharts) |
| Vitest and Testing Library | Frontend and PaySetu tests | [B50](#b50-vitest-and-testing-library) |
| oxlint | Frontend linter | [B51](#b51-oxlint) |
| OpenAI chat completions API and the `openai` SDK | The protocol Prahari speaks; PaySetu's client | [B52](#b52-the-openai-api-shape-and-the-openai-sdk) |
| Gemini and Groq | Real LLM providers | [B53](#b53-llm-providers-gemini-and-groq) |
| Shell scripts | Fetching the models, building the user guide PDF | [B54](#b54-shell-scripts) |

**Planned or mentioned, but not used in the code:** Playwright end-to-end tests, ESLint and
Prettier, and Mockito-heavy unit tests appear in `docs/PLAN.md`. The repository has no
Playwright tests (it appears only in lockfiles, as an optional peer of Vitest's browser mode),
uses oxlint instead of ESLint, and uses Mockito in a single test class. There is also no JPA or
Hibernate, no Redis, no Kafka, no Kubernetes and no OpenTelemetry.

---

## Tooling and collaboration

### B1. Git

**1. What it is.** Git records snapshots of a folder over time. Think of a save-game system
for code: each **commit** is a save point you can return to, and **branches** let you try
something without touching the main save.

**2. Why it exists.** Many people change the same code. Git lets each one work separately,
merge the results, and see who changed what and why.

**3. Core concepts.**

- **Repository**: the folder plus its full history (in `.git/`).
- **Commit**: a snapshot with a message. `git commit -m "fix: settle budget once"`.
- **Branch**: a movable name for a line of commits. `main` is the default.
- **Staging area**: you choose which changes go into the next commit (`git add`).
- **Remote**: a copy on a server (GitHub), usually called `origin`. `git push`, `git pull`.
- **Merge** and **rebase**: two ways to combine branches.
- **`.gitignore`**: files Git must never track, such as `.env`, `node_modules/`, `target/`.

**4. How Prahari uses it.** One repository holds backend, frontend, example app, evals,
load test, deployment and docs. Branch names follow the change type (`fix/backend-review`,
`feat/ui-polish`). Commits follow **Conventional Commits** (`feat:`, `fix:`, `test:`, `ci:`,
`docs:`, `chore:`), with a body that explains *why* (`CLAUDE.md`). Not used: Git LFS, submodules.

**5. Commands.**

```bash
git switch -c fix/my-change          # new branch
git status                           # what changed
git add -p                           # stage piece by piece
git commit -m "fix: explain why in the body"
git log --oneline -10                # recent history
git push -u origin fix/my-change     # publish the branch
```

**6. Pitfalls and self-check.** Committing secrets (once pushed, consider them leaked and
rotate them). Huge mixed commits that are hard to review. Working directly on `main`.

- Why does `.env` belong in `.gitignore`, and what must you do if a key was committed anyway?
- What is the difference between `git add` and `git commit`?

**7. Learn more.** *Pro Git* (the free book on git-scm.com); Conventional Commits specification.

### B2. GitHub, pull requests and protected `main`

**1. What it is.** GitHub hosts Git repositories and adds collaboration tools. A **pull request**
(PR) is a request to merge a branch, with a page for review, comments and automated checks.
Think of it as a proposal that must be approved before it changes the official copy.

**2. Why it exists.** It gives every change a review step and a record of the discussion.

**3. Core concepts.**

- **Pull request**: diff + discussion + checks for one branch.
- **Branch protection**: rules on `main`, such as "changes only via PR" and "these checks must pass".
- **Required status checks**: CI jobs that must be green before merging.
- **Squash merge**: all commits of a PR become one commit on `main`. History stays one commit per change.
- **`gh` CLI**: GitHub from the terminal (`gh pr create`, `gh pr checks`).

**4. How Prahari uses it.** `main` is protected: changes go through a PR, merged with squash
(the history shows one commit per PR, for example `fix: backend hardening ... (#15)`). CodeQL
job names `Analyze (java-kotlin)` and `Analyze (javascript-typescript)` are required checks, so
they must not be renamed (`CLAUDE.md`). Not used: GitHub Packages, GitHub Pages.

**5. Commands.**

```bash
gh pr create --base main --title "fix: ..." --body "Why and what"
gh pr checks             # watch CI on the PR
gh pr view --web
```

**6. Pitfalls and self-check.** Renaming a CI job breaks branch protection (the required check
never reports). Large PRs get shallow reviews.

- Why does squash merging make `git log` on `main` easier to read?
- What happens to a PR if a required check is renamed in the workflow file?

**7. Learn more.** GitHub Docs: "About pull requests", "About protected branches", "GitHub CLI manual".

### B3. GitHub Actions CI

**1. What it is.** GitHub Actions runs scripts on GitHub's machines when something happens in
the repository (a push, a PR, a schedule). Think of a robot that builds and tests every change
before a human reviews it.

**2. Why it exists.** "Works on my machine" is not proof. CI (continuous integration) checks
every change the same way, on a clean machine.

**3. Core concepts.**

- **Workflow**: a YAML file in `.github/workflows/`.
- **Trigger** (`on:`): `push`, `pull_request`, `schedule` (cron), `workflow_dispatch` (manual).
- **Job**: runs on one fresh virtual machine (`runs-on: ubuntu-latest`). Jobs run in parallel unless `needs:` orders them.
- **Step**: a shell command (`run:`) or a reusable action (`uses: actions/checkout@v7`).
- **Cache**: reuse downloaded dependencies (`cache: maven`, `cache: npm`).
- **Artifacts**: files saved from a run (test reports).
- **Concurrency**: cancel an older run of the same branch when a new push arrives.

**4. How Prahari uses it.**

| Workflow | Job | What it does |
|---|---|---|
| `ci.yml` | Backend (build, tests, coverage) | Java 21, check the docs bundle, fetch both models, `./mvnw -B verify`, upload test and JaCoCo reports |
| `ci.yml` | Frontend (types, lint, tests, build) | Node 22, `npm ci`, `tsc`, `oxlint`, Vitest, `vite build` |
| `ci.yml` | Example chatbot (types, tests, build) | `npm ci`, Vitest, build |
| `ci.yml` | Docker image | After backend: builds `backend/Dockerfile` with Buildx, no push |
| `ci.yml` | Secret scan | gitleaks over the full history |
| `codeql.yml` | Analyze (java-kotlin), Analyze (javascript-typescript) | See B4 |
| `keepalive.yml` | ping | Every 10 min, `curl $BACKEND_URL/livez`, only if the variable is set |

`ci.yml` and `codeql.yml` default to `permissions: contents: read` and `keepalive.yml` to `permissions: {}` (least privilege). Not used: deployment from CI
(Render and Vercel deploy from Git themselves), self-hosted runners, evals or the load test in CI.

**5. Commands and config.** Edit `.github/workflows/*.yml`. Run the same checks locally before
pushing (see `CLAUDE.md` "Commands").

**6. Pitfalls and self-check.** Tests that need Docker fail on machines without it (GitHub's
Ubuntu runners have it). Forgetting `if: always()` loses reports from failed runs.

- Which job must finish before the Docker image job starts, and why might that be useful?
- Why does the backend job download the embedding model before running tests?

**7. Learn more.** GitHub Docs: "Understanding GitHub Actions", "Workflow syntax".

### B4. CodeQL

**1. What it is.** CodeQL is GitHub's static analysis engine. It turns code into a database
and runs security queries against it. Think of a spell-checker for security bugs.

**2. Why it exists.** It finds bug patterns such as SQL injection, path traversal and unsafe
deserialization before they ship.

**3. Core concepts.** **Languages** (`java-kotlin`, `javascript-typescript`); **build mode**
(`manual` compiles the code yourself; `none` analyses source without building); **alerts**
appear under the repository's Security tab.

**4. How Prahari uses it.** `.github/workflows/codeql.yml` runs on PRs, pushes to `main`, and
weekly (Monday cron). Java is compiled with `./mvnw -B -q compile -DskipTests`. Job names are
required checks. Not used: custom CodeQL queries.

**5. Commands and config.** Only the workflow file. Findings are reviewed on GitHub.

**6. Pitfalls and self-check.** A matrix job name comes from `name: Analyze (${{ matrix.language }})`;
changing the matrix renames the required check.

- Why does the Java analysis need a build step and the TypeScript analysis not?
- Why also run on a weekly schedule when the code did not change?

**7. Learn more.** GitHub Docs: "About code scanning with CodeQL".

### B5. Dependabot

**1. What it is.** A GitHub bot that opens PRs to update dependencies. Think of a reminder
service that also writes the change for you.

**2. Why it exists.** Old libraries carry known vulnerabilities; updating by hand is easy to forget.

**3. Core concepts.** **Ecosystems** (maven, npm, github-actions, docker), **schedule**,
**groups** (one PR for several related updates), **ignore** rules.

**4. How Prahari uses it.** `.github/dependabot.yml`: weekly updates for Maven (`/backend`,
Spring packages grouped), npm (`/frontend` and `/examples/paysetu-support`, dev dependencies
grouped), GitHub Actions, and the backend Docker base image, ignoring major
`eclipse-temurin` upgrades to stay on Java 21 LTS. At most 5 open PRs per ecosystem.

**5. Commands and config.** Edit `.github/dependabot.yml`. Each update PR runs full CI.

**6. Pitfalls and self-check.** Merging a major upgrade without reading its release notes.

- Why is the Java base image pinned to major version 21?
- What protects `main` from a Dependabot PR that breaks the build?

**7. Learn more.** GitHub Docs: "Dependabot version updates", "dependabot.yml options".

### B6. gitleaks

**1. What it is.** A scanner that searches Git history for secrets (API keys, tokens,
passwords). Think of a metal detector at the door.

**2. Why it exists.** A secret pushed once stays in history even after deletion.

**3. Core concepts.** **Rules** (built-in patterns for many key formats), **allowlist**
(known safe strings), **full-history scan** versus scanning only new commits, `--redact` (do
not print found secrets).

**4. How Prahari uses it.** The `Secret scan` CI job runs the gitleaks Docker image (v8.24.3)
over the whole history with `.gitleaks.toml`. The allowlist permits only documented local
defaults (`local-dev-pepper-change-me`, ...), documentation placeholders like
`Bearer pk_live_...`, and the synthetic data in `evals/` and `backend/src/test/`.

**5. Commands.** `docker run --rm -v "$PWD:/repo" ghcr.io/gitleaks/gitleaks:v8.24.3 git /repo --config /repo/.gitleaks.toml --redact`

**6. Pitfalls and self-check.** Adding broad allowlist patterns that hide real leaks.

- Why does the job check out with `fetch-depth: 0`?
- If gitleaks flags a real key, is deleting the line enough?

**7. Learn more.** gitleaks README on GitHub.

---

## Containers and hosting

### B7. Docker

**1. What it is.** Docker packages an application with its runtime and libraries into an
**image**, and runs images as **containers**. Think of a shipping container: whatever is inside,
every port and ship handles it the same way.

**2. Why it exists.** The same image runs on a laptop, in CI and on Render, so "it works here
but not there" problems shrink.

**3. Core concepts.**

- **Image**: a read-only template, built from a **Dockerfile**. **Container**: a running instance.
- **Layers**: each Dockerfile instruction adds a cached layer. Put rarely changing steps first.
- **Multi-stage build**: build in a big image (`FROM ... AS build`), copy only the result into a small runtime image.
- **Ports**: `-p 8080:8080` maps host port to container port.
- **Volumes**: storage that outlives the container (database files).
- **Networks**: containers on one network reach each other by service name (`postgres:5432`).
- **ENV**, **USER** (run as non-root), **HEALTHCHECK**, **ENTRYPOINT**.

**4. How Prahari uses it.** `backend/Dockerfile` has three stages:

1. `build` (`eclipse-temurin:21-jdk`): copies `pom.xml` first and runs `dependency:go-offline`
   so dependencies are cached, then compiles and extracts Spring Boot **layers**.
2. `model`: downloads the embedding model and the opt-in name model, and checks the SHA-256 of
   both models.
3. Runtime (`eclipse-temurin:21-jre`): non-root user `prahari`, copies model and layers
   (least-changing first), sets memory-tuned `JAVA_TOOL_OPTIONS` for 512 MB (the comments
   explain each flag), `HEALTHCHECK` on `/livez`.

`deploy/frontend.Dockerfile` builds the SPA with `node:22-alpine` and serves it with
`nginx:1.27-alpine`. Tests use Docker through Testcontainers (B34). Not used: Docker Hub
publishing, image signing.

**5. Commands.**

```bash
docker build -t prahari-gateway backend
docker run --rm -p 8080:8080 --env-file .env prahari-gateway   # never print .env
docker ps; docker logs <id>; docker stop <id>
```

**6. Pitfalls and self-check.** Copying source before dependency files kills layer caching.
Forgetting that the JVM heap is only part of container memory. Running as root.

- Why is `pom.xml` copied and dependencies downloaded before `src/`?
- What does the checksum line in the `model` stage protect against?
- Why does the runtime stage use a JRE image rather than a JDK image?

**7. Learn more.** Docker Docs: "Dockerfile reference", "Multi-stage builds", "Docker overview".

### B8. Docker Compose

**1. What it is.** Compose starts several containers from one YAML file. Think of a recipe card
that lists every dish for a meal and the order to cook them.

**2. Why it exists.** A full stack (database, backend, frontend, monitoring) would otherwise
need many long `docker run` commands.

**3. Core concepts.** **Services**, **profiles** (start optional groups), **depends_on** with
**healthcheck** conditions, named **volumes**, environment variables with defaults
(`${VAR:-default}`), `build:` versus `image:`.

**4. How Prahari uses it.** `deploy/docker-compose.yml`:

| Service | Profile | Details |
|---|---|---|
| `postgres` | (always) | `pgvector/pgvector:pg16`, port 5432, volume `pgdata`, `pg_isready` health check |
| `backend` | `app` | Built from `backend/`, port 8080, `mem_limit: 512m` (like Render), waits for a healthy Postgres |
| `frontend` | `app` | nginx with the built SPA on port 3000 |
| `prometheus` | `observability` | Port 9090, scrapes `backend:9091/actuator/prometheus` |
| `grafana` | `observability` | Port 3001, anonymous viewer, provisioned dashboard |

**5. Commands.**

```bash
docker compose -f deploy/docker-compose.yml up -d postgres                  # database only
docker compose -f deploy/docker-compose.yml --profile app up --build        # full stack on :3000
docker compose -f deploy/docker-compose.yml --profile app --profile observability up
docker compose -f deploy/docker-compose.yml down        # add -v to also delete the database volume
```

**6. Pitfalls and self-check.** `down -v` deletes your local data. `depends_on` without a
health condition only waits for start, not readiness.

- Why does the backend wait for `service_healthy` rather than just `depends_on: postgres`?
- Which service can reach port 9091, and why is that port not public on Render?

**7. Learn more.** Docker Docs: "Compose file reference", "Use profiles with Compose".

### B9. nginx

**1. What it is.** A fast web server and reverse proxy. Think of a receptionist who hands out
brochures (static files) and forwards calls (API requests) to the right office.

**2. Why it exists.** Serving static files and proxying are common needs; nginx does both
efficiently.

**3. Core concepts.** `server` and `location` blocks, `proxy_pass`, `try_files` (SPA fallback
to `index.html`), `proxy_buffering`, timeouts, `client_max_body_size`, response headers.

**4. How Prahari uses it.** Only in the local full stack: `deploy/nginx.conf` serves the
built SPA, proxies `/api/` and `/v1/` to `backend:8080` with **buffering off** (so SSE events
flow immediately), `proxy_read_timeout 300s` (long streams), `client_max_body_size 2m`, and
long-lived caching for `/assets/`. The backend also sends `X-Accel-Buffering: no` on streams,
which tells nginx-style proxies not to buffer. In production, Vercel rewrites play this role.

**5. Config.** `deploy/nginx.conf`, copied in `deploy/frontend.Dockerfile`.

**6. Pitfalls and self-check.** Proxy buffering silently breaks streaming (the client gets
everything at the end).

- What would a user see in the playground if `proxy_buffering` were on?
- Why does `location /` use `try_files $uri /index.html`?

**7. Learn more.** nginx documentation: "ngx_http_proxy_module", "Beginner's Guide".

### B10. Vercel

**1. What it is.** A hosting platform for frontends and small serverless functions. Think of
a print shop that also lets you run a tiny counter service, but only when a customer walks in.

**2. Why it exists.** Static sites and small APIs without managing servers; free tier for hobby use.

**3. Core concepts.** **Static hosting** with a global CDN; **rewrites** (serve another URL's
content at a path); **headers**; **Vercel Functions** (one file in `api/` = one endpoint,
started on demand); **environment variables** set in the project settings.

**4. How Prahari uses it.**

- `frontend/vercel.json`: builds with Vite, rewrites `/api/*` and `/v1/*` to the Render
  backend (same origin, so no CORS and cookies work), sends every other path to `index.html`,
  and sets security headers (Content-Security-Policy, HSTS, `X-Frame-Options: DENY`, ...).
- `examples/paysetu-support/api/chat.ts`: a Vercel Function exporting `POST(request)` that
  enforces a 64 KiB body limit and calls `server/chat.ts`. `PRAHARI_API_KEY` lives only in
  Vercel's environment variables. Its `vercel.json` sets security headers.

Live URLs: dashboard `https://prahari-ai-sigma.vercel.app` (root `frontend/`), PaySetu
`https://paysetu-support.vercel.app` (root `examples/paysetu-support/`).

Not used: Vercel Edge Middleware, Vercel Postgres or KV.

**5. Commands and config.** Projects are linked in the Vercel dashboard; `vercel.json` in each
app root.

**6. Pitfalls and self-check.** A variable prefixed `VITE_` is compiled into browser code; a
secret must never have that prefix.

- Why does the dashboard work without any CORS configuration on the backend?
- Where does the PaySetu Prahari key live, and why can the browser not read it?

**7. Learn more.** Vercel Docs: "Rewrites", "Vercel Functions", "Project configuration (vercel.json)".

### B11. Render

**1. What it is.** A cloud platform that runs web services, including Docker images. Think of
renting a small flat: you bring the furniture (your container), they provide the building.

**2. Why it exists.** Running a container on the internet without managing servers.

**3. Core concepts.** **Web service**, **Blueprint** (`render.yaml`, infrastructure as code),
**health check path**, **environment variables** (`sync: false` = set by hand, never in Git),
**free plan** limits.

**4. How Prahari uses it.** `deploy/render.yaml`: one free Docker web service in Singapore
built from `backend/Dockerfile`, health check `/livez` (liveness, so a database blip does not
restart the instance and reload the model), secrets entered by hand, `PRAHARI_SECURE_COOKIES=true`,
`LOG_FORMAT=ecs`, `DB_POOL_SIZE=5`. `PRAHARI_TRUSTED_PROXY_HOPS=4` is set in the Render
dashboard, not in the Blueprint. The live backend is `https://prahari-ai-csfx.onrender.com`,
on Neon. Free-plan facts from the README: 512 MB RAM, sleeps after
15 minutes idle, the first request after that takes about a minute (the UI shows a "waking up"
banner). `keepalive.yml` can ping it every 10 minutes; its comment notes that one always-on
service uses about 744 of Render's 750 free instance hours per month.

**5. Config.** `deploy/render.yaml`; the Render dashboard for secret values.

**6. Pitfalls and self-check.** Memory: heap + native ONNX memory + threads must fit in 512 MB.
Cold starts. Render stops the process about 30 s after `SIGTERM`, which is why shutdown phases
are capped at 15 s.

- Why `/livez` and not `/readyz` for Render's health check?
- What two things make the first request after idle slow?

**7. Learn more.** Render Docs: "Blueprint specification", "Free instance types", "Health checks".

### B12. Neon

**1. What it is.** Hosted, serverless PostgreSQL. Think of a library that closes its doors
when nobody is inside and reopens when someone knocks.

**2. Why it exists.** A real Postgres without running a server, with a free tier.

**3. Core concepts.** **Compute** separate from **storage**; **scale to zero**; connection
strings with `sslmode=require`; extensions such as `vector`.

**4. How Prahari uses it.** Production database (README deployment table): 1 GB storage on
the free plan, scales to zero when idle. `render.yaml` suggests a Neon region near Singapore.
Flyway creates the schema and the `vector` extension at start-up. Maintenance jobs delete old
rows to stay small. Not used: Neon branching, its serverless HTTP driver (the backend uses
normal JDBC).

**5. Config.** `SPRING_DATASOURCE_URL=jdbc:postgresql://<neon-host>/<db>?sslmode=require` plus
username and password in Render.

**6. Pitfalls and self-check.** Waking a scaled-to-zero database adds latency to the first
query. Too many connections on a small plan (hence `DB_POOL_SIZE=5`).

- Why is the pool size lower on Render than locally?
- Which job keeps storage under the free limit?

**7. Learn more.** Neon Docs: "Connect from any application", "pgvector extension".

---

## Java backend

### B13. Java 21

**1. What it is.** A typed, compiled language that runs on the **JVM** (Java Virtual
Machine). Version 21 is a **long-term support** (LTS) release. Think of the JVM as a universal
adapter: the same compiled code runs on any operating system.

**2. Why it exists.** Large, long-lived server software with strong tooling and libraries.

**3. Core concepts used here.**

```java
record Usage(int promptTokens, int completionTokens, boolean estimated) { }   // data class
int rank = switch (mode) { case ALLOW -> 0; case REDACT -> 1; case BLOCK -> 2; };  // switch expression
if (node instanceof ObjectNode obj) { obj.put("model", m); }                     // pattern matching
String sql = """
    SELECT id FROM api_keys WHERE prefix = ?
    """;                                                                          // text block
Thread.ofVirtual().name("request-log-writer").start(this::loop);                 // virtual thread
var list = new ArrayList<String>();                                               // local type inference
```

Also: `Optional`, streams, `java.util.concurrent` (`ArrayBlockingQueue`, `AtomicInteger`,
`ThreadPoolExecutor`), `BigDecimal` for money, `java.time` (`Instant`, `Duration`, `ZoneId`),
`java.net.http.HttpClient`, `javax.crypto.Mac`, `java.security.MessageDigest`.

**4. How Prahari uses it.** All backend code in `backend/src/main/java/ai/prahari/`. Dozens of
files declare records. Virtual threads serve every request (`spring.threads.virtual.enabled`)
and run background loops (`RequestLogWriter`, `LiveEvents`, the SSE reader in
`OpenAiCompatibleProvider`). The JDK `HttpClient` calls providers (`ProviderRegistry`). ONNX
calls run on platform threads to avoid pinning. Not used: sealed classes, record patterns in
`switch`, preview features, Kotlin.

**5. Commands.** `java -version` (must show 21); the build uses Maven (B14). Temurin is the JDK
distribution used in CI and Docker.

**6. Pitfalls and self-check.** `double` for money (use `BigDecimal`); blocking inside
`synchronized` on a virtual thread in Java 21 (pins the carrier); `==` on strings.

- What does a record generate, and can you change its fields after creation?
- Why does `LocalOnnxEmbeddingProvider` submit work to a `ThreadPoolExecutor` instead of
  calling the model directly?
- Why is `BigDecimal` used for INR amounts?

**7. Learn more.** dev.java "Learn" tutorials; JEP 444 (virtual threads), JEP 395 (records),
JEP 441 (pattern matching for switch).

### B14. Maven and the Maven Wrapper

**1. What it is.** Maven builds Java projects: it downloads dependencies, compiles, runs tests
and packages a JAR, driven by `pom.xml`. The **wrapper** (`./mvnw`) downloads the right Maven
version for you. Think of `pom.xml` as a shopping list plus cooking steps.

**2. Why it exists.** Repeatable builds with declared dependencies instead of JAR files copied by hand.

**3. Core concepts.**

- **Coordinates**: `groupId:artifactId:version`.
- **Parent POM**: `spring-boot-starter-parent` 4.2.1 manages versions of most libraries.
- **BOM** (bill of materials): a POM that pins the versions of a family of libraries; the Spring Boot parent plays this role here.
- **Scopes**: `compile`, `runtime`, `test`, `provided`.
- **Lifecycle phases**: `validate` → `compile` → `test` → `package` → `verify` → `install`.
  Running a phase runs all earlier phases.
- **Plugins** do the work in phases: compiler, Surefire (tests), Spring Boot (repackage), JaCoCo.

**4. How Prahari uses it.** `backend/pom.xml`: Java 21; versions as properties
(`resilience4j.version`, `jjwt.version`, `onnxruntime.version`, ...); the compiler keeps
parameter names (`<parameters>true</parameters>`) and runs the configuration processor; the
Spring Boot plugin adds `build-info`; JaCoCo's agent runs during tests and writes a report in
`verify`. All tests, including Testcontainers integration tests, run in the `test` phase
(Surefire). The wrapper pins Maven 3.10.3 (`backend/.mvn/wrapper/maven-wrapper.properties`).
Not used: Gradle, multi-module builds, the Failsafe plugin.

**5. Commands.**

```bash
cd backend
./mvnw -B verify                          # compile, all tests, coverage report
./mvnw -B -Dtest='GatewayIntegrationTest' test
./mvnw -B -q package -DskipTests          # JAR only
./mvnw spring-boot:run                    # run locally
```

**6. Pitfalls and self-check.** Calling a system `mvn` with another version instead of
`./mvnw`. Adding a dependency version that fights the parent's managed version.

- Which phase produces the JaCoCo report, and which earlier phases does `verify` include?
- Why do most dependencies in `pom.xml` have no `<version>`?

**7. Learn more.** Maven "Introduction to the Build Lifecycle"; Maven Wrapper documentation.

### B15. Spring Boot 4

**1. What it is.** A framework that assembles a Java server from parts with sensible defaults.
Think of a house kit: you choose rooms (starters), Spring builds the frame and plumbing, you
decorate (your classes).

**2. Why it exists.** Wiring web servers, databases, security and config by hand is long and
error-prone.

**3. Core concepts.**

- **Starters**: dependency bundles (`spring-boot-starter-webmvc`, `-jdbc`, `-security`, `-validation`, `-flyway`, `-actuator`).
- **Auto-configuration**: if a library is on the classpath, Spring creates sensible beans (a `DataSource` from `spring.datasource.*`, a `JdbcClient`, an `ObjectMapper`).
- **Beans and dependency injection**: `@Service`, `@Component`, `@Repository`, `@RestController`, `@Configuration` + `@Bean`. Constructor injection only.
- **Configuration**: `application.yml` + environment variables. `@ConfigurationProperties` binds a tree to a record; `@Value("${prahari.timeouts.provider:60s}")` reads one value with a default.
- **Web MVC**: `@RestController`, `@GetMapping`/`@PostMapping`, `@RequestBody @Valid`, `@RequestHeader`, `@PathVariable`; `@RestControllerAdvice` + `@ExceptionHandler` map exceptions to responses; `ProblemDetail` for RFC 9457.
- **Bean Validation**: `@NotBlank`, `@Size`, `@Email`, `@Min`, `@DecimalMin`, `@Digits` on request records.
- **Transactions**: `@Transactional`, or `TransactionTemplate` for a block of code.
- **Scheduling**: `@EnableScheduling` + `@Scheduled(fixedDelayString = "PT5M")` or `cron`.
- **Lifecycle**: `ApplicationRunner` (run once at start), `SmartLifecycle` (start/stop in phases), graceful shutdown.
- **Conditional beans**: `@ConditionalOnProperty` turns features on or off.

**4. How Prahari uses it.**

| Feature | Where |
|---|---|
| Entry point, `@EnableScheduling`, `@EnableConfigurationProperties` | `…/prahari/PrahariGatewayApplication.java` |
| Typed config | `…/prahari/common/PrahariProperties.java` (`prahari.*`) |
| Controllers | `ChatCompletionsController`, `admin/*Controller`, `admin/auth/AuthController`, `demo/DemoController` |
| Exception handlers | `GatewayExceptionHandler` (OpenAI envelope), `AdminExceptionHandler` (problem details) |
| Validation | Request records in `KeysController`, `PoliciesController`, `AuthController`, `DemoController` |
| Transactions | `BudgetService` (`@Transactional`), `CacheRepository.findNearest` (`TransactionTemplate`, read-only) |
| Scheduling | `BudgetService.releaseStaleReservations`, `MaintenanceJobs` |
| Lifecycle | `TenantBootstrap` (`ApplicationRunner`), `RequestLogWriter` and `LiveEvents` (`SmartLifecycle`) |
| Conditional feature | `AskController`, `AskService` and `DocsIndex` (`@ConditionalOnProperty(prahari.ask.enabled)`) |
| Graceful shutdown, virtual threads | `application.yml` |

Not used: Spring profiles (`@Profile`, `application-<profile>.yml`), Spring Data/JPA, WebFlux,
Spring Cloud.

**5. Commands and config.** `backend/src/main/resources/application.yml` (all settings with
environment overrides); `./mvnw spring-boot:run`.

**6. Pitfalls and self-check.** Field injection and circular dependencies; calling a
`@Transactional` method from the same class (the proxy is bypassed, so no transaction);
`@Scheduled` without `@EnableScheduling` does nothing.

- Why would `this.reserve(...)` inside `BudgetService` not start a new transaction?
- How does `@Value("${prahari.timeouts.stream-idle:30s}")` become a `Duration`?
- What decides the order in which `RequestLogWriter` and the web server stop?

**7. Learn more.** Spring Boot Reference Documentation ("Core features", "Web", "Data",
"Graceful shutdown"); Spring Framework Reference ("Core: IoC container", "Transactions").

### B16. Spring Boot Actuator

**1. What it is.** Production endpoints built into Spring Boot: health, info, metrics. Think
of a car's dashboard lights.

**2. Why it exists.** Platforms need to know if the app is alive and ready; operators need numbers.

**3. Core concepts.** **Endpoints** (`/actuator/health`, `/actuator/prometheus`), **exposure**
settings, **liveness and readiness groups**, a separate **management port**.

**4. How Prahari uses it.** `application.yml`: management port 9091 (`MANAGEMENT_PORT`),
exposes `health`, `info`, `prometheus`; probes enabled with **additional paths** `/livez` and
`/readyz` on the main port; readiness includes `readinessState` and `db`. Render uses `/livez`.
Not used: `/actuator/env`, `/actuator/heapdump` (not exposed, which is safer).

**5. Commands.** `curl localhost:8080/livez`, `curl localhost:8080/readyz`,
`curl localhost:9091/actuator/prometheus | grep prahari_`.

**6. Pitfalls and self-check.** Exposing all actuator endpoints publicly leaks configuration.

- Why are metrics on a separate port?
- What makes `/readyz` fail but `/livez` stay healthy?

**7. Learn more.** Spring Boot Reference: "Production-ready features".

### B17. Spring Security

**1. What it is.** A framework of servlet **filters** that authenticate requests and enforce
access rules. Think of airport security: a fixed line of checkpoints every passenger walks
through before reaching the gate.

**2. Why it exists.** Security code is easy to get subtly wrong; a tested framework handles
CSRF, headers, password encoding and access rules.

**3. Core concepts.**

- **SecurityFilterChain**: the ordered filters for matching requests.
- **Authentication** in the **SecurityContext**: who the caller is, with **authorities** (`ROLE_ADMIN`).
- **Authorization rules**: `requestMatchers(...).permitAll()`, `.anyRequest().authenticated()`.
- **Method security**: `@EnableMethodSecurity` + `@PreAuthorize("hasAnyRole('OWNER','ADMIN')")`.
- **CSRF protection**: a token in a cookie that must be echoed in a header.
- **Stateless sessions**: no server-side `HttpSession`; identity comes from a token each request.
- **PasswordEncoder**: `BCryptPasswordEncoder`.

**4. How Prahari uses it.** `…/prahari/admin/auth/SecurityConfig.java`: stateless; SPA CSRF
mode with `CookieCsrfTokenRepository` (`XSRF-TOKEN` cookie, `X-XSRF-TOKEN` header,
`SameSite=Strict`); CSRF ignored for `/v1/**` (API keys, no cookies), `/api/v1/ask/**`
and `/api/v1/demo/**` (only `/api/v1/demo/scenarios/**` when the demo is off);
basic auth, form login and default logout disabled; a custom `SessionCookieFilter` reads the
JWT cookie and loads the user's current role from the database; public paths listed with
`permitAll`; `Referrer-Policy: no-referrer`; a plain 401 entry point. `@PreAuthorize` guards
every write in `KeysController` and `PoliciesController`. The `/v1` API key check is *not* a
Spring Security filter: `ChatCompletionsController` calls `ApiKeyService.authenticate` itself.
Not used: OAuth2, SAML, server-side sessions, remember-me.

**5. Config.** `SecurityConfig.java`; tests in `AdminApiIntegrationTest`.

**6. Pitfalls and self-check.** Disabling CSRF for cookie-authenticated endpoints; trusting
role claims inside a token without checking the database; forgetting `@EnableMethodSecurity`
(then `@PreAuthorize` is ignored).

- Why is CSRF safe to ignore for `/v1/**` but not for `/api/v1/keys`?
- Where does the role in the `SecurityContext` come from: the JWT or the database?

**7. Learn more.** Spring Security Reference: "Architecture", "CSRF", "Method Security".

### B18. Jackson 3

**1. What it is.** The standard Java JSON library. Think of a translator between Java objects
and JSON text.

**2. Why it exists.** Every web API reads and writes JSON.

**3. Core concepts.** `ObjectMapper` (or `JsonMapper`) reads and writes; **tree model**
(`JsonNode`, `ObjectNode`, `ArrayNode`) for JSON you do not want to map to a class;
**data binding** of records. Jackson 3 moved to the package `tools.jackson.*` (Jackson 2 used
`com.fasterxml.jackson.*`); annotations stay in `com.fasterxml.jackson.annotation`.

**4. How Prahari uses it.** The gateway keeps chat requests as `ObjectNode` trees, so unknown
OpenAI fields pass through untouched (`GatewayService`, `OpenAiCompatibleProvider`,
`CacheKeys`). Admin DTOs are records bound automatically. `CachedCompletion` is stored as
JSONB. `…/prahari/common/Json.java` holds null-safe helpers. jjwt uses Jackson to serialise
claims (`jjwt-jackson`).

**5. Commands.** None; Spring Boot auto-configures the mapper.

**6. Pitfalls and self-check.** Importing `com.fasterxml.jackson.databind` (Jackson 2) by
mistake; mutating a shared request tree (the code uses `deepCopy()` before rewriting `model`).

- Why does the gateway use a tree model instead of a `ChatRequest` class?
- Why does `RoutingService` deep-copy the body before setting `model`?

**7. Learn more.** Jackson project README on GitHub ("Jackson 3 migration guide").

### B19. Spring JdbcClient

**1. What it is.** A small fluent API for running SQL from Java. Think of a typed SQL notepad:
you write the query, bind parameters, and map rows.

**2. Why it exists.** Plain JDBC is verbose; ORMs (JPA) hide the SQL. `JdbcClient` keeps the
SQL visible with little code.

**3. Core concepts.**

```java
jdbc.sql("SELECT ... FROM api_keys k WHERE k.prefix = ?")
    .param(prefix)
    .query(ApiKeyRepository::map)   // RowMapper
    .optional();
```

Positional (`?`) and named (`:key`) parameters; `.update()` returns the row count;
`.query(Class)` maps simple values; batch inserts go through `JdbcTemplate`.

**4. How Prahari uses it.** Every repository and service with SQL: `ApiKeyRepository`,
`PolicyRepository`, `CacheRepository`, `BudgetService`, `RateLimiter`, `RequestsController`,
`AuditService`, `MaintenanceJobs`, `RequestLogWriter` (batch). Postgres-specific SQL
(`ON CONFLICT`, `RETURNING`, `::vector`, `ANY(?)`, `date_bin`, `percentile_cont`) is written
directly. Not used: JPA/Hibernate, Spring Data repositories, jOOQ.

**5. Commands.** None; read the SQL text blocks next to each method.

**6. Pitfalls and self-check.** String concatenation of user input into SQL (always bind
parameters). Forgetting that `.optional()` throws if more than one row returns.

- How would you safely add a `model` filter to a query?
- Why does explicit SQL suit the rate limiter better than an ORM?

**7. Learn more.** Spring Framework Reference: "Data Access with JDBC" (`JdbcClient`).

### B20. PostgreSQL 16

**1. What it is.** An open-source relational database. Think of a set of very strict
spreadsheets that never lose a row and let many people edit safely at once.

**2. Why it exists.** Durable, consistent storage with a powerful SQL dialect.

**3. Core concepts.**

- **Tables, types** (`UUID`, `TEXT`, `NUMERIC(16,6)`, `JSONB`, `TEXT[]`, `TIMESTAMPTZ`, `DATE`).
- **Constraints**: `PRIMARY KEY`, `UNIQUE`, `FOREIGN KEY ... ON DELETE CASCADE`, `CHECK (spent_inr >= 0)`.
- **Indexes**: B-tree for equality and ranges; unique indexes; HNSW from pgvector.
- **Transactions** and row locks; `UPDATE ... WHERE <condition>` is atomic per row.
- **Upsert**: `INSERT ... ON CONFLICT (...) DO UPDATE ... WHERE ...` and `DO NOTHING`.
- **`RETURNING`**: get the affected rows back.
- Functions used: `now()` (transaction start), `clock_timestamp()` (real time), `GREATEST`,
  `LEAST`, `date_bin`, `percentile_cont`, `set_config`.

**4. How Prahari uses it.** The only data store: tenants, users, keys, policies, budgets,
prices, cache, request logs, audit events, rate-limit buckets, documentation embeddings (see 04 §5). Budgets and rate
limits rely on single atomic statements. Not used: stored procedures, triggers, row-level
security, logical replication, `LISTEN/NOTIFY`.

**5. Commands.**

```bash
docker compose -f deploy/docker-compose.yml up -d postgres
docker exec -it prahari-postgres-1 psql -U prahari -d prahari   # container name may differ; check `docker ps`
\dt                      -- list tables
\d cache_entries         -- describe a table
```

**6. Pitfalls and self-check.** `now()` is constant inside a transaction (the token bucket
needs `clock_timestamp()`); NUL bytes are rejected in `TEXT` and `JSONB`; floating point for money.

- Why does `budget_periods` have a `UNIQUE (api_key_id, period_type, period_start)` constraint?
- What does `RETURNING` tell `RateLimiter` that a plain `UPDATE` would not?

**7. Learn more.** PostgreSQL Documentation ("Tutorial", "INSERT ... ON CONFLICT", "Concurrency Control").

### B21. pgvector

**1. What it is.** A PostgreSQL extension that adds a vector column type and nearest-neighbour
search. Think of a map where each sentence is a pin, and you ask "which pins are closest to this one?".

**2. Why it exists.** Store embeddings next to normal data instead of running a separate vector database.

**3. Core concepts.**

```sql
CREATE EXTENSION IF NOT EXISTS vector;
embedding vector(384)
CREATE INDEX ON cache_entries USING hnsw (embedding vector_cosine_ops);
SELECT 1 - (embedding <=> '[0.1, ...]'::vector) AS similarity ... ORDER BY embedding <=> ... LIMIT 5;
SELECT set_config('hnsw.iterative_scan', 'relaxed_order', true);   -- pgvector ≥ 0.8
```

`<=>` is cosine distance, `<->` Euclidean, `<#>` negative inner product. HNSW is approximate;
filters run after the index scan unless iterative scan is on.

**4. How Prahari uses it.** `V1__baseline.sql` creates the extension, `cache_entries.embedding
vector(384)` and the HNSW cosine index. `CacheRepository.findNearest` filters by tenant, scope,
`embedding_model` and expiry, takes 5 candidates, and turns on iterative scan when the
installed version supports it. Vectors are sent as text literals cast with `::vector`. Not used:
IVFFlat indexes, the pgvector Java library, half-precision vectors.

**5. Config.** Use the `pgvector/pgvector:pg16` image locally and in Testcontainers; Neon has
the extension.

**6. Pitfalls and self-check.** Comparing vectors from different models; zero vectors (cosine
undefined); forgetting that HNSW plus a selective `WHERE` can return fewer rows than `LIMIT`.

- Why does the query filter by `embedding_model`?
- Why is the CTE `MATERIALIZED` and re-sorted after a relaxed-order scan?

**7. Learn more.** pgvector README on GitHub (sections "HNSW", "Iterative index scans").

### B22. Flyway

**1. What it is.** A database migration tool. Think of numbered renovation steps for a house:
each step runs once, in order, and is written in a logbook.

**2. Why it exists.** Every environment (laptop, CI, Neon) must reach the same schema reliably.

**3. Core concepts.** Versioned files `V<n>__description.sql`; the history table
`flyway_schema_history` with checksums; migrate on start-up; never edit an applied file.

**4. How Prahari uses it.** `spring-boot-starter-flyway` + `flyway-database-postgresql`
migrate on start. Files in `backend/src/main/resources/db/migration/`: `V1__baseline.sql`
through `V9__cache_guard_reset.sql` (04 §5). Not used: repeatable (`R__`) migrations, Java migrations, undo.

**5. Commands.** Add `V10__your_change.sql`; restart the app or run the tests.

**6. Pitfalls and self-check.** Editing an applied file changes its checksum and start-up
fails. Long-locking migrations on big tables.

- What happens if you edit `V3__budget_precision.sql` after it ran in production?
- Why did V5 drop `idx_cache_exact` and create `uq_cache_exact`?

**7. Learn more.** Flyway Documentation: "Concepts: Migrations".

### B23. HikariCP

**1. What it is.** The default JDBC connection pool in Spring Boot. Think of a taxi rank:
cabs wait ready instead of being built for each trip.

**2. Why it exists.** Opening a database connection is slow (TCP + TLS + auth).

**3. Core concepts.** `maximum-pool-size`, `minimum-idle`, `connection-timeout` (wait for a
free connection), leaks (connections not returned).

**4. How Prahari uses it.** `application.yml`: `maximum-pool-size: ${DB_POOL_SIZE:10}`,
`minimum-idle: 1`, `connection-timeout: 15000` (Neon needs a few seconds to resume after a pause), and the driver property
`logServerErrorDetail: false` so redacted prompt values never appear in error messages. With
virtual threads, the pool, not the thread count, limits concurrent queries.

**5. Config.** `DB_POOL_SIZE` (5 on Render).

**6. Pitfalls and self-check.** Huge pools overload a small database; holding a connection
during a slow provider call (the gateway does not: each SQL statement borrows and returns).

- With thousands of virtual threads, what stops the database being overloaded?
- What happens to a request when all connections are busy for more than 15 s?

**7. Learn more.** HikariCP README ("About Pool Sizing").

### B24. Caffeine

**1. What it is.** An in-memory Java cache library. Think of sticky notes on your monitor:
fast to read, and you throw them away after a while.

**2. Why it exists.** Avoid repeating the same database lookup many times per second.

**3. Core concepts.** `Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(15)).maximumSize(...)`,
`get(key, loader)`, `invalidate`, `invalidateAll`.

**4. How Prahari uses it.**

| Cache | TTL | Where |
|---|---|---|
| API-key principals | 15 s | `ApiKeyService` |
| User session state | 10 s | `UserSessions` |
| Budget limits | 30 s | `BudgetService` |
| Model prices | 5 min | `PricingService` |
| Name detection results (text hash and positions only) | 30 min after last use | `LoadingNameFinder` |
| Compiled deny-list and banned-phrase patterns | none, 256 lists each | `CustomTermsDetector`, `OutputGuard` |

Each cache is per instance; revocation evicts locally at once and other instances catch up
within the TTL. Not used: a distributed cache (Redis).

**5. Config.** Constants in each class.

**6. Pitfalls and self-check.** Stale data across instances; caching failures.

- Why is the key cache short (15 s) and evicted again after commit on revoke?
- What would break if prices were cached for a day?

**7. Learn more.** Caffeine wiki on GitHub ("Population", "Eviction").

### B25. Resilience4j circuit breaker

**1. What it is.** A Java fault-tolerance library; Prahari uses only its circuit breaker.
Think of a household fuse that trips after repeated faults and is tested again later.

**2. Why it exists.** Stop sending traffic to a failing dependency, so callers fail fast and the
dependency can recover.

**3. Core concepts.** States closed, open, half-open; **sliding window** (count- or
time-based); failure-rate and slow-call thresholds; `tryAcquirePermission()`, `onSuccess`,
`onError`; a **registry** of named breakers.

**4. How Prahari uses it.** `RoutingService.newBreakerRegistry()`: count window 20, minimum 5
calls, 50% failure rate, slow call 20 s at 80%, open 15 s, 2 half-open trial calls. The code
calls the breaker API by hand (not decorators), because it must classify errors itself:
non-retryable 4xx count as success for the breaker; a started stream reports its outcome later
through `StreamOutcome`. Gauge `prahari_circuit_state`. The demo outage uses a private
registry. Not used: Resilience4j Retry, RateLimiter, Bulkhead, TimeLimiter, or the Spring Boot
integration (Prahari has its own fallback loop and Postgres rate limiter).

**5. Config.** In code (`RoutingService`), not YAML.

**6. Pitfalls and self-check.** Counting caller errors as provider failures; forgetting to
release a half-open permit when code throws unexpectedly (the code calls `onError`).

- Why does a 400 from a provider call `breaker.onSuccess`?
- Why does a breaker need a minimum number of calls before judging?

**7. Learn more.** Resilience4j documentation: "CircuitBreaker".

### B26. ONNX Runtime, MiniLM and the tokenizer

**1. What it is.** **ONNX** is a portable file format for trained neural networks; **ONNX
Runtime** executes it. **all-MiniLM-L6-v2** is a small sentence-embedding model (384 numbers
out, 128 tokens in). A **tokenizer** splits text into the model's word pieces. ONNX Runtime
has an official Java binding; **DJL** (Deep Java Library) provides the HuggingFace tokenizer
binding. Think of a pocket translator that turns sentences into map coordinates,
running on your own machine.

**2. Why it exists.** Embeddings without sending text to a third party and without API quota.

**3. Core concepts.** Model file (`model.onnx`, about 90 MB) and `tokenizer.json`;
inference = tokenise → run the network → pool → normalise; **truncation** beyond the token
limit; native code via JNI.

**4. How Prahari uses it.** `…/prahari/embedding/LocalOnnxEmbeddingProvider.java` loads
`model.onnx` and `tokenizer.json` from `PRAHARI_EMBEDDING_MODEL_DIR`, runs the ONNX session
directly, and mean-pools the token vectors over the attention mask in plain Java, plus an untruncated `HuggingFaceTokenizer` to detect prompts
longer than 128 tokens (those become exact-only). Inference runs on 1–2 platform threads with a
bounded queue (256) and a 10 s timeout. `EmbeddingConfig` falls back to
`HashingEmbeddingProvider` if loading fails; tests use the hashing embedder. The model is
fetched by `scripts/fetch-embedding-model.sh` (local, CI) or the Dockerfile `model` stage, both
SHA-256 verified. Not used: GPU, Spring AI (its wrapper pulled in the PyTorch engine and did not fit in 512 MB).

**5. Commands.** `scripts/fetch-embedding-model.sh` once; `PRAHARI_EMBEDDING_PROVIDER=hashing`
to skip the model.

**6. Pitfalls and self-check.** Silent truncation (the tail of a long prompt is ignored);
native calls pinning virtual threads; memory: the session is created from the file path, so
the model never passes through the Java heap (the Dockerfile keeps the heap at 45%).

- Why are prompts over 128 tokens excluded from semantic matching?
- What happens to semantic caching if the model fails to load?

**7. Learn more.** ONNX Runtime docs; Sentence-Transformers model card for all-MiniLM-L6-v2;
Spring AI Reference "Transformers (ONNX) Embeddings"; DJL docs "HuggingFace tokenizers".

### B27. JWT with jjwt

**1. What it is.** A **JWT** (JSON Web Token) is a signed, base64url-encoded JSON payload;
**jjwt** is the Java library that builds and verifies them. Think of a stamped visitor pass:
the guard checks the stamp, not a guest list.

**2. Why it exists.** Stateless authentication: the server verifies a signature instead of
storing sessions.

**3. Core concepts.** Header, payload (**claims**: `sub`, `iss`, `exp`, custom), signature;
**HS256** = HMAC-SHA-256 with a shared secret; expiry; revocation needs extra state.

```java
Jwts.builder().issuer("prahari").subject(userId).claim("tv", tokenVersion)
    .expiration(...).signWith(key).compact();
Jwts.parser().verifyWith(key).requireIssuer("prahari").build().parseSignedClaims(token);
```

**4. How Prahari uses it.** `…/prahari/admin/auth/JwtService.java` issues 8-hour tokens with
`tid`, `email`, `role` and `tv` (token version) and rejects tokens without `tv`. The token
lives in the `prahari_session` cookie. `SessionCookieFilter` checks `tv` against
`users.token_version`, so logout and password changes revoke every copy. Not used: RS256 key
pairs, refresh tokens, tokens in `localStorage`.

**5. Config.** `PRAHARI_SECURITY_JWT_SECRET` (≥ 32 bytes, different from the pepper; checked by `SecretsCheck`).

**6. Pitfalls and self-check.** Weak secrets; trusting claims without checking current state;
storing tokens where JavaScript can read them.

- Why is a role change effective immediately even though the old JWT still says the old role?
- What does bumping `token_version` do to stolen cookies?

**7. Learn more.** RFC 7519 (JWT); jjwt README.

### B28. BCrypt and HMAC-SHA-256

**1. What it is.** **BCrypt** is a deliberately slow password hash with a built-in salt.
**HMAC-SHA-256** is a fast keyed hash. Think of BCrypt as a heavy safe for guessable things
(passwords), and HMAC as a seal stamped with a secret ring (random keys).

**2. Why it exists.** Stored credentials must be useless to someone who steals the database.

**3. Core concepts.** Salt, cost factor (BCrypt 12 ≈ 2^12 rounds), pepper (a server-side
secret), constant-time comparison (`MessageDigest.isEqual`), BCrypt's 72-byte input limit.

**4. How Prahari uses it.** Passwords: `BCryptPasswordEncoder(12)` in `SecurityConfig`; login
uses a dummy hash for unknown emails so timing does not reveal which emails exist; passwords are
limited to 72 characters. API keys: `ApiKeyService.hash` = HMAC-SHA-256 with
`PRAHARI_SECURITY_KEY_PEPPER`, hex-encoded, compared with `MessageDigest.isEqual` (ADR-0009).
SHA-256 (unkeyed) also builds cache keys (`CacheKeys.sha256`). Not used: Argon2, scrypt.

**5. Config.** The pepper and JWT secret come from the environment only.

**6. Pitfalls and self-check.** Using a fast hash for passwords; comparing hashes with
`equals` (timing leak); reusing one secret for two purposes.

- Why is a fast hash fine for a 40-character random key but not for a password?
- What does the pepper add if the database alone is stolen?

**7. Learn more.** OWASP "Password Storage Cheat Sheet"; RFC 2104 (HMAC).

### B29. Server-Sent Events (SSE)

**1. What it is.** A simple HTTP format for one-way streaming from server to browser: an open
response with `Content-Type: text/event-stream` and lines like `data: ...`. Think of a radio
broadcast: the listener tunes in and the station keeps talking.

**2. Why it exists.** Push updates over plain HTTP without WebSockets.

**3. Core concepts.** Events separated by a blank line; fields `data:`, `event:`, `id:`;
comments start with `:` (keep-alives); the browser `EventSource` reconnects automatically;
proxies must not buffer.

**4. How Prahari uses it.** Two places:

- **Streaming completions** (OpenAI format, `data:` lines ending with `data: [DONE]`):
  written by hand in `ServletStreamSink`; read from providers in `OpenAiCompatibleProvider`.
- **Live dashboard feed**: Spring's `SseEmitter` in `LiveEvents` with named events `ready` and
  `request` and 25 s keep-alive comments; read by `EventSource` in
  `frontend/src/hooks/useLiveEvents.ts`.

Not used: WebSockets, `Last-Event-ID` resume.

**5. Commands.** `curl -N` shows a stream as it arrives:
`curl -N -H "Authorization: Bearer $PRAHARI_KEY" -H "Content-Type: application/json" -d '{"model":"prahari/fast","stream":true,"messages":[{"role":"user","content":"hi"}]}' localhost:8080/v1/chat/completions`

**6. Pitfalls and self-check.** Buffering proxies; errors after headers are sent; idle
connections silently dying (hence heartbeats).

- How does the gateway report an error after it has already sent `200`?
- Why does `LiveEvents` send a comment every 25 s?

**7. Learn more.** WHATWG HTML Standard "Server-sent events"; MDN "Using server-sent events".

### B30. Micrometer, Prometheus and Grafana

**1. What it is.** **Micrometer** is a metrics API for Java; **Prometheus** is a time-series
database that scrapes metrics over HTTP; **Grafana** draws dashboards from Prometheus. Think of
a fitness tracker (Micrometer), the phone app that stores your data (Prometheus), and the charts
screen (Grafana).

**2. Why it exists.** See trends, alert on problems, compare before and after changes.

**3. Core concepts.** Counter, gauge, timer, distribution summary; **tags** (labels) such as
`model`, `status`, `cache`; scrape interval; PromQL queries like `rate(prahari_requests_total[1m])`.

**4. How Prahari uses it.** `micrometer-registry-prometheus` exposes `/actuator/prometheus`
on port 9091. `GatewayService.finish` records `prahari_request_duration`,
`prahari_requests_total`, `prahari_stage_duration_ms`, cost, savings, tokens, fallbacks; other
classes record redactions, cache errors, provider failures, circuit state, log queue drops and
live-event drops. `deploy/prometheus.yml` scrapes every 15 s. Grafana (profile
`observability`) is provisioned from `deploy/grafana/` with a "Prahari AI gateway" dashboard:
requests per second and p95 latency by cache outcome, pipeline stage p95, redactions per minute,
provider failures, request-log queue and drops. The in-app dashboard uses the database, not
Prometheus. Not used: tracing, hosted Prometheus on Render.

**5. Commands.** `docker compose -f deploy/docker-compose.yml --profile app --profile observability up`,
then Prometheus on :9090 and Grafana on :3001.

**6. Pitfalls and self-check.** High-cardinality tags (never tag with request IDs or user
text); exposing metrics publicly.

- Why is `model` a fine tag but `request_id` is not?
- Where would you look to see whether the request-log queue is dropping entries?

**7. Learn more.** Micrometer docs ("Concepts"); Prometheus docs ("Metric types", "Querying basics"); Grafana docs ("Provisioning").

### B31. springdoc-openapi

**1. What it is.** A library that generates an OpenAPI description and Swagger UI from Spring
controllers. Think of automatic API brochures.

**2. Why it exists.** Up-to-date API documentation without writing it by hand.

**3. Core concepts.** OpenAPI 3 JSON, Swagger UI, paths configured in properties.

**4. How Prahari uses it.** `springdoc-openapi-starter-webmvc-ui`; JSON at `/api/v1/openapi`,
UI at `/api/v1/docs`; switched by `SPRINGDOC_ENABLED` (default true); public in
`SecurityConfig`. Not used: generated clients.

**5. Commands.** Open `http://localhost:8080/api/v1/docs`.

**6. Pitfalls and self-check.** Exposing internal endpoints in public docs.

- How would you turn the docs off in production?

**7. Learn more.** springdoc-openapi documentation.

### B32. UUIDv7 with `uuid-creator`

**1. What it is.** UUIDv7 is a 128-bit ID that starts with a millisecond timestamp.
`uuid-creator` generates them in Java. Think of ticket numbers that also show when they were printed.

**2. Why it exists.** Random UUIDv4 IDs scatter across an index; time-ordered IDs insert at the end and sort by time.

**3. Core concepts.** Timestamp prefix + random bits; globally unique without coordination.

**4. How Prahari uses it.** `…/prahari/common/Ids.java`: `UuidCreator.getTimeOrderedEpoch()`
for every row ID, and `newRequestId()` = `req_` + 32 hex characters for
`x-prahari-request-id`. Keyset pagination orders by `(created_at, id)`.

**5. Commands.** None.

**6. Pitfalls and self-check.** IDs leak creation time (acceptable here).

- Why do time-ordered IDs make B-tree inserts cheaper?

**7. Learn more.** RFC 9562 (UUID versions, including v7).

---

## Backend testing and measurement

### B33. JUnit 5, AssertJ and Mockito

**1. What it is.** **JUnit** (Prahari uses JUnit Jupiter 6.1, the successor of JUnit 5 with the same annotations) runs Java tests; **AssertJ** writes readable assertions;
**Mockito** creates fake objects. Think of an exam (JUnit), its marking scheme (AssertJ) and
actors who play other students (Mockito).

**2. Why it exists.** Automated, repeatable checks of behaviour.

**3. Core concepts.** `@Test`, `@ParameterizedTest` with sources, `@BeforeAll`, `@Tag`,
`@EnabledIfEnvironmentVariable`; `assertThat(x).isEqualTo(y)`, `assertThatThrownBy(...)`;
`mock(...)`, `verify(...)`, `never()`.

**4. How Prahari uses it.** All backend tests (04 §10). Evals are tagged `eval` and enabled
only with `PRAHARI_EVALS=true`. Mockito appears only in `ResponseCacheTest` (to prove the
embedder or repository is never called in certain cases); most tests use real objects or real
Postgres.

**5. Commands.** `./mvnw -B test`, `./mvnw -B -Dtest='PiiDetectorTest' test`.

**6. Pitfalls and self-check.** Over-mocking (tests pass, production fails); order-dependent tests.

- Why do evals not run in a normal `./mvnw verify`?
- When is a mock better than a real object?

**7. Learn more.** JUnit User Guide; AssertJ "Core assertions guide"; Mockito Javadoc.

### B34. Testcontainers

**1. What it is.** A library that starts real services in Docker containers for tests. Think
of a flight simulator using a real engine instead of a drawing of one.

**2. Why it exists.** Fakes (like an in-memory database) behave differently from production.

**3. Core concepts.** Container classes (`PostgreSQLContainer`), `@ServiceConnection` (Spring
Boot wires the datasource automatically), container reuse across a test class or context.

**4. How Prahari uses it.** `backend/src/test/java/ai/prahari/TestcontainersConfiguration.java`
starts `pgvector/pgvector:pg16` with `@ServiceConnection`. `integration/IntegrationTestBase`
shares one Spring context and container across all integration test classes.
`TestPrahariGatewayApplication` runs the app locally against a container.

**5. Commands.** Docker must be running; then `./mvnw -B verify`.

**6. Pitfalls and self-check.** Tests fail without Docker; each new Spring context starts a
new container (slow), hence the shared base class.

- Why use the pgvector image and not plain `postgres`?
- What does `@ServiceConnection` save you from writing?

**7. Learn more.** Testcontainers for Java docs; Spring Boot Reference "Testcontainers".

### B35. WireMock

**1. What it is.** A fake HTTP server you program from tests. Think of a stunt double for the
real provider that does exactly the dangerous moves you ask for.

**2. Why it exists.** Test timeouts, errors and odd responses that real providers rarely produce on demand.

**3. Core concepts.** Stubs (`stubFor(post(...).willReturn(aResponse().withStatus(429)))`),
delays, chunked bodies, request verification, dynamic ports.

**4. How Prahari uses it.** `provider/OpenAiCompatibleProviderTest` starts a `WireMockServer`
on a dynamic port and checks success, 429 with `Retry-After`, 5xx, 400, timeouts, refused
connections, SSE parsing, in-band errors, stalled bodies, idle timeout and maximum duration.

**5. Commands.** `./mvnw -B -Dtest='OpenAiCompatibleProviderTest' test`.

**6. Pitfalls and self-check.** Stubs that drift from the real API (compare with provider docs).

- How would you test the 30 s idle timeout without waiting 30 s?

**7. Learn more.** WireMock documentation ("Stubbing", "Simulating faults").

### B36. ArchUnit

**1. What it is.** A library that tests code structure. Think of building-code inspections for packages.

**2. Why it exists.** Architecture rules erode silently unless a test fails.

**3. Core concepts.** `noClasses().that().resideInAPackage("..pii..").should().dependOnClassesThat().resideInAPackage("org.springframework..")`.

**4. How Prahari uses it.** `arch/ArchitectureTest`: `pii` and the cache guards are
framework-free; `gateway` uses no repositories; core packages do not depend on `admin` or
`demo` (04 §1).

**5. Commands.** Runs with all tests.

**6. Pitfalls and self-check.** Rules so broad they block reasonable code.

- Why keep the PII package free of Spring?

**7. Learn more.** ArchUnit User Guide.

### B37. jqwik

**1. What it is.** A property-based testing engine for the JUnit Platform. Instead of a few examples, it
generates hundreds of random inputs and checks a rule for each. Think of a tireless tester who
tries every odd way to cut a cake.

**2. Why it exists.** Edge cases nobody thought of.

**3. Core concepts.** `@Property(tries = 500)`, `@ForAll` parameters, generators
(`@Provide`), constraints (`@IntRange`, `@Size`), **shrinking** (a failing input is reduced to
a minimal example).

**4. How Prahari uses it.** `pii/StreamingRestorerPropertiesTest`: for any text and any list of
cut points, restoring chunk by chunk equals restoring the whole text.

**5. Commands.** `./mvnw -B -Dtest='StreamingRestorerPropertiesTest' test`.

**6. Pitfalls and self-check.** Properties that restate the implementation.

- What property would you write for `Checksums.verhoeffCheckDigit`?

**7. Learn more.** jqwik User Guide.

### B38. JaCoCo

**1. What it is.** A Java code-coverage tool. Think of a highlighter that marks every line the tests ran.

**2. Why it exists.** Shows untested code; it does not prove tests are good.

**3. Core concepts.** Agent instruments classes during tests; report in `verify`; line and branch coverage.

**4. How Prahari uses it.** `jacoco-maven-plugin` in `pom.xml`; HTML report in
`backend/target/site/jacoco/`, uploaded by CI. The README reports 93.9% line coverage of the core
packages and 92.3% overall (both rounded to one decimal from `jacoco.csv`). No coverage gate fails the build.

**5. Commands.** `./mvnw -B verify`, then open `backend/target/site/jacoco/index.html`.

**6. Pitfalls and self-check.** Chasing 100% with assertion-free tests.

- Why is high coverage not the same as correct behaviour?

**7. Learn more.** JaCoCo documentation ("Maven plug-in").

### B39. k6

**1. What it is.** A load-testing tool scripted in JavaScript. Think of a crowd simulator for your API.

**2. Why it exists.** Measure throughput and latency percentiles under concurrency.

**3. Core concepts.** **Virtual users** (VUs), **scenarios** and **executors** (`constant-vus`,
`ramping-vus`), **checks**, **thresholds** (`http_req_failed: rate<0.01`), tags, custom metrics.

**4. How Prahari uses it.** `loadtest/gateway.js` runs three scenarios in sequence: `cache_hit`
(20 VUs, 30 s), `cache_miss` (20 VUs, 30 s), `mixed` (ramp to 40 VUs). Thresholds: under 1%
failures and cache-hit p95 under 100 ms. `loadtest/overhead.sql` computes gateway overhead from
`request_logs` as total latency minus the `provider` stage time. Results: `loadtest/results/local-2026-12-10.md`.

**5. Commands.** `PRAHARI_KEY=pk_live_... BASE_URL=http://localhost:8080 k6 run loadtest/gateway.js`,
or with Docker: `docker run --rm -i -e PRAHARI_KEY -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < loadtest/gateway.js`.

**6. Pitfalls and self-check.** Measuring the rate limiter instead of the gateway (use a key
with high limits); a laptop's own noise.

- Why does the script warm the cache in `setup()`?
- Why subtract the provider stage time to measure the gateway's own overhead?

**7. Learn more.** Grafana k6 documentation ("Scenarios", "Thresholds").

### B40. Python for eval datasets

**1. What it is.** Small Python scripts that generate labelled test data. Think of a question
paper generator.

**2. Why it exists.** Hundreds of varied, synthetic, labelled cases are faster to generate than to write.

**3. Core concepts.** `random` with a fixed seed (reproducible), JSON Lines files (one JSON object per line).

**4. How Prahari uses it.** `evals/cache/generate.py` writes `pairs.jsonl`; `evals/pii/generate.py`
writes `cases.jsonl`; both use only the standard library. The four `holdout.jsonl`
files (cache, PII, names, Ask Prahari) are hand-written and
must not be used for tuning (`CLAUDE.md`). Java eval tests read these files and write
`evals/results/*.md`.

**5. Commands.** `python3 evals/cache/generate.py`; then the eval command in `CLAUDE.md`.

**6. Pitfalls and self-check.** Tuning against the held-out set; real personal data (never; synthetic only).

- Why does a held-out set give a more honest false-hit rate?

**7. Learn more.** `evals/README.md`; Python docs "random", "json".

---

## Frontend and the example app

### B41. Node.js and npm

**1. What it is.** **Node.js** runs JavaScript outside the browser; **npm** installs packages
listed in `package.json`. Think of Node as the kitchen and npm as the grocery delivery.

**2. Why it exists.** Build tools (Vite, TypeScript, Vitest) and server code (PaySetu's function) run on Node.

**3. Core concepts.** `package.json` (`dependencies`, `devDependencies`, `scripts`),
`package-lock.json` (exact versions), `node_modules/`, `npm ci` (clean install from the lock
file), `npx` (run a local tool), `"type": "module"` (ES modules).

**4. How Prahari uses it.** Two apps: `frontend/` and `examples/paysetu-support/`, each with its
own lock file. Use Node 22 or newer (Vite 8 needs ^20.19 or >=22.12; CI uses 22). Scripts: the dashboard has `dev`,
`build` (`tsc -b && vite build`), `lint` (oxlint) and `preview` (no `test` script: run `npx vitest run`);
the chatbot has `dev`, `build`, `typecheck`, `test` and `preview` (no `lint`). Not used: Yarn, pnpm, monorepo workspaces.

**5. Commands.** `npm ci`, `npm run dev`, `npm run build`, `npx vitest run`.

**6. Pitfalls and self-check.** `npm install` changing the lock file unexpectedly in CI (use `npm ci`).

- What is the difference between `npm install` and `npm ci`?

**7. Learn more.** Node.js docs; npm Docs ("package.json", "npm ci").

### B42. TypeScript

**1. What it is.** JavaScript with static types, checked before running. Think of a spell-checker for data shapes.

**2. Why it exists.** Catch wrong property names and `undefined` errors at build time.

**3. Core concepts.** Types and interfaces, unions (`'exact' | 'miss'`), generics, `strict`
mode, `noUncheckedIndexedAccess` (array access may be `undefined`), path aliases (`@/`),
`type` imports.

**4. How Prahari uses it.** TypeScript 7 (`~7.1.2`) in both apps, `strict: true`,
`noUncheckedIndexedAccess`, `noUnusedLocals`, `erasableSyntaxOnly`, alias `@/*` → `src/*`
(`frontend/tsconfig.app.json`). API types are inferred from Zod schemas (`z.infer`), so there is
one source of truth. PaySetu shares types between browser and server in `shared/types.ts`.

**5. Commands.** `npx tsc -p tsconfig.app.json --noEmit` (frontend); `npm run typecheck` (PaySetu).

**6. Pitfalls and self-check.** Types vanish at runtime: server data must still be validated (Zod).

- Why does a TypeScript type not protect you from a changed API response?

**7. Learn more.** TypeScript Handbook.

### B43. React 19

**1. What it is.** A library for building UIs from **components**: functions that take data and
return markup. Think of LEGO bricks that redraw themselves when their data changes.

**2. Why it exists.** Keeping complex UIs in sync with changing data by hand is error-prone.

**3. Core concepts.** JSX, props, state (`useState`), effects (`useEffect` for subscriptions
like `EventSource`), refs, context, custom hooks (`useLiveEvents`, `useMe`), `lazy` + `Suspense`
for code splitting, `StrictMode` (runs effects twice in development to expose bugs).

**4. How Prahari uses it.** Dashboard and public pages in `frontend/src/` (layouts, pages,
components); PaySetu UI in `examples/paysetu-support/src/`. Pages are `lazy`-loaded
(`lazyPages.ts`). Server state lives in TanStack Query, not in component state. Not used:
Redux, Next.js, server components, class components.

**5. Commands.** `npm run dev` (dashboard on 5173, PaySetu on 5174).

**6. Pitfalls and self-check.** Missing effect cleanup (leaked `EventSource` connections);
breaking the rules of hooks (oxlint enforces them).

- What does the cleanup function in `useLiveEvents` close, and why does it matter in StrictMode?

**7. Learn more.** react.dev "Learn React".

### B44. Vite

**1. What it is.** A dev server with instant reload and a production bundler. Think of a
kitchen that serves dishes as you cook them during practice, and packs neat lunchboxes for delivery.

**2. Why it exists.** Fast feedback while developing; small optimised files for production.

**3. Core concepts.** `vite.config.ts`, plugins, dev **proxy**, code splitting, `import.meta.env`
(only `VITE_*` variables reach the browser), `loadEnv`, `configureServer` middleware.

**4. How Prahari uses it.** `frontend/vite.config.ts`: React and Tailwind plugins, `@` alias,
dev proxy for `/api` and `/v1` to `VITE_BACKEND_URL` or `localhost:8080` (same origin, like
Vercel in production), Vitest settings. `examples/paysetu-support/vite.config.ts` adds a dev
middleware that serves `POST /api/chat` with the same `handleChat` as the Vercel Function, and
runs on port 5174.

**5. Commands.** `npm run dev`, `npm run build`, `npm run preview`.

**6. Pitfalls and self-check.** Putting a secret in a `VITE_` variable exposes it in the bundle.

- How does the dashboard reach the backend in development without CORS?

**7. Learn more.** Vite Guide ("Features", "Server options", "Env variables").

### B45. Tailwind CSS v4 and UI helpers

**1. What it is.** **Tailwind** styles elements with small utility classes (`px-4 text-sm`).
Version 4 is configured in CSS. Helpers: `clsx` + `tailwind-merge` (the `cn()` function combine
classes safely), **class-variance-authority** (CVA, named button variants), **lucide-react**
(icons), **Fontsource Geist** (self-hosted fonts). Think of Tailwind as a box of labelled
stickers you put straight onto elements.

**2. Why it exists.** Consistent design without writing and naming lots of custom CSS.

**3. Core concepts.** Utility classes, responsive prefixes (`md:`), state variants
(`hover:`), dark mode variant, design tokens in `@theme`.

**4. How Prahari uses it.** `@tailwindcss/vite` plugin (no `tailwind.config.js`).
`frontend/src/index.css` imports the Geist and Instrument Serif fonts and Tailwind, defines a class-based dark variant
(`@custom-variant dark`), and declares tokens in `@theme` (brand colours, shadows, animations).
`frontend/src/lib/cn.ts` merges classes; `components/ui/button-variants.ts` uses CVA.
Fonts are bundled locally, which fits the strict Content-Security-Policy (`font-src 'self'`).

**5. Commands.** Nothing extra; Vite compiles it.

**6. Pitfalls and self-check.** Building class names dynamically (`"text-" + color`) so
Tailwind cannot see them; conflicting classes (fixed by `tailwind-merge`).

- Why does `cn("px-2", "px-4")` return only `px-4`?

**7. Learn more.** Tailwind CSS docs ("Theme variables", "Dark mode"); CVA docs.

### B46. React Router

**1. What it is.** Maps URLs to React components inside a single-page app. Think of signposts inside one building.

**2. Why it exists.** Bookmarkable URLs and back-button support without page reloads.

**3. Core concepts.** `createBrowserRouter` with nested routes, layouts with `<Outlet>`,
`useParams`, `useNavigate`, `useSearchParams`, error elements.

**4. How Prahari uses it.** Package `react-router` (v8) in `frontend/src/router.tsx`:
`PublicLayout` for `/`, `/demo`, `/docs`, `/guide`, `/login`; `AppLayout` for `/app/...`; a
`RouteErrorPage`; `NotFoundPage` for `*` (04 §8.1). `LoginPage` validates the `next` parameter
to avoid open redirects. Not used: data loaders/actions (TanStack Query fetches data).

**5. Commands.** None.

**6. Pitfalls and self-check.** Open redirects through unvalidated `next=` parameters; hosting
must rewrite unknown paths to `index.html` (Vercel and nginx do).

- Why does refreshing `/app/keys` on Vercel still work?

**7. Learn more.** React Router docs.

### B47. TanStack Query

**1. What it is.** A library that fetches, caches and refreshes server data in React. Think of
a personal assistant who remembers answers and re-checks them when they get old.

**2. Why it exists.** Loading, error, caching, retry and refetch logic is the same everywhere.

**3. Core concepts.** `QueryClient`, **query keys** (`['requests', filters]`), `useQuery`,
`useInfiniteQuery` (cursor pages), `useMutation`, `invalidateQueries`, `setQueryData`,
`staleTime`, `retry`.

**4. How Prahari uses it.** `frontend/src/main.tsx`: `staleTime` 15 s, no refetch on focus,
retry up to 2 times only for network errors and 5xx. `useQuery` for reads, `useMutation` +
invalidation for writes (keys, policies), `useInfiniteQuery` with `nextCursor` on the requests
page, `setQueryData(['me'], ...)` after login. Live events trigger coalesced invalidations.
PaySetu does not use it.

**5. Commands.** None.

**6. Pitfalls and self-check.** Retrying 4xx errors (pointless); unstable query keys causing refetch loops.

- Why are 401 and 403 never retried?

**7. Learn more.** TanStack Query docs ("Important Defaults", "Query Keys", "Infinite Queries").

### B48. Zod

**1. What it is.** A TypeScript library that validates data at runtime against a schema and
infers types from it. Think of a customs officer who checks every parcel against the declaration.

**2. Why it exists.** TypeScript types disappear at runtime; network data can be anything.

**3. Core concepts.**

```ts
const KeySchema = z.object({ id: z.string(), name: z.string(), status: z.enum(['ACTIVE', 'REVOKED']) })
type Key = z.infer<typeof KeySchema>
KeySchema.parse(json)   // throws if the shape is wrong
```

**4. How Prahari uses it.** Zod 4. `frontend/src/lib/schemas.ts` defines every response shape;
`lib/api.ts` parses every response. `useLiveEvents` parses each SSE event. PaySetu's
`server/chat.ts` validates incoming chat requests (`ChatRequestSchema`).

**5. Commands.** None.

**6. Pitfalls and self-check.** Schemas drifting from the backend (CI tests catch some; the
parse error is loud on purpose).

- What happens in the UI if the backend renames a field?

**7. Learn more.** Zod documentation.

### B49. Recharts

**1. What it is.** A React charting library built on SVG. Think of chart-shaped LEGO bricks.

**2. Why it exists.** Charts from data with React components instead of drawing code.

**3. Core concepts.** `ResponsiveContainer`, `AreaChart`, `Area`, `XAxis`, `YAxis`, `Tooltip`, `CartesianGrid`.

**4. How Prahari uses it.** `frontend/src/components/charts/TimeSeriesChart.tsx` draws the
overview time series. The stage waterfall (`StageWaterfall.tsx`) is plain HTML/CSS, not Recharts.

**5. Commands.** None.

**6. Pitfalls and self-check.** A chart inside a zero-height parent renders nothing (`ResponsiveContainer` needs a sized parent).

- Why might a chart disappear inside a collapsed flex container?

**7. Learn more.** Recharts docs and examples.

### B50. Vitest and Testing Library

**1. What it is.** **Vitest** is a fast test runner built on Vite; **Testing Library** renders
components and queries them like a user would; **jsdom** fakes a browser in Node; **jest-dom**
adds matchers like `toBeInTheDocument`; **user-event** simulates typing and clicks. Think of a
robot user that reads the screen and presses buttons.

**2. Why it exists.** Test UI behaviour, not implementation details.

**3. Core concepts.** `describe`/`it`/`expect`, `render`, `screen.getByRole`, `findBy...`
(async), mocking `fetch` with `vi.fn()`.

**4. How Prahari uses it.** Dashboard tests (78) in the `__tests__` folders under
`frontend/src/pages/`, `pages/app/`, `layouts/` and `components/` (`ask`, `demo`, `landing`,
`motion`); PaySetu tests in
`examples/paysetu-support/src/__tests__/` (38 tests: server handler with a fake Prahari,
per-visitor limit, chat storage, and the UI).
Setup files import `@testing-library/jest-dom/vitest`.

**5. Commands.** `npx vitest run` (once), `npx vitest` (watch mode).

**6. Pitfalls and self-check.** Querying by CSS class instead of role or label; forgetting to
await async UI.

- Why is `getByRole('button', { name: /create key/i })` better than querying a class name?

**7. Learn more.** Vitest Guide; Testing Library docs ("Guiding principles", "Queries").

### B51. oxlint

**1. What it is.** A very fast JavaScript/TypeScript linter written in Rust. Think of a
proofreader for code style and common bugs.

**2. Why it exists.** Catch bugs (like breaking the rules of hooks) before review.

**3. Core concepts.** Rules, plugins, severity (`error`, `warn`), config file.

**4. How Prahari uses it.** `frontend/.oxlintrc.json` enables the `react`, `typescript` and
`oxc` plugins; `react/rules-of-hooks` is an error. `npm run lint` in CI. Zero warnings is the
team rule (`CLAUDE.md`). Not used: ESLint, Prettier.

**5. Commands.** `npm run lint`.

**6. Pitfalls and self-check.** Ignoring warnings until they pile up.

- What does the rules-of-hooks rule prevent?

**7. Learn more.** Oxc project docs ("Oxlint").

---

## The AI layer

### B52. The OpenAI API shape and the `openai` SDK

**1. What it is.** OpenAI's chat completions API is the request/response format most LLM tools
speak (Part A §A3). The `openai` npm package is the official client. Think of a common plug
shape: any appliance that fits the socket works.

**2. Why it exists.** One client works with many providers and gateways that copy the format.

**3. Core concepts.** `new OpenAI({ baseURL, apiKey, timeout, maxRetries })`,
`client.chat.completions.create({...})`, `.withResponse()` (body plus raw response headers),
`OpenAI.APIError` (with `status`, `code`, `headers`), streaming with `stream: true`.

**4. How Prahari uses it.** The gateway *implements* the shape (`/v1/chat/completions`,
`/v1/models`, OpenAI error envelope). PaySetu *calls* it with the `openai` SDK v7 in
`examples/paysetu-support/server/chat.ts`: `baseURL` = `PRAHARI_BASE_URL`, one attempt with a
55 s timeout (a sleeping Render backend needs about a minute to wake), `.withResponse()` to read the `x-prahari-*` headers. PaySetu does not stream. The
backend does not use any OpenAI library; it forwards JSON with the JDK `HttpClient`.

**5. Config.** PaySetu's `PRAHARI_BASE_URL`, `PRAHARI_API_KEY`, `PRAHARI_MODEL` (server-side only).

**6. Pitfalls and self-check.** Putting the API key in browser code; SDK retries hiding a
`429`, or doubling a cold-start wait (here `maxRetries: 0`).

- Why does PaySetu call `.withResponse()` instead of just awaiting `create(...)`?
- What changes in the Python SDK snippet in file 01 to point it at Prahari?

**7. Learn more.** OpenAI API Reference ("Chat Completions"); `openai-node` README.

### B53. LLM providers: Gemini and Groq

**1. What it is.** Companies that run models behind an API. **Gemini** (Google) offers an
OpenAI-compatible endpoint; **Groq** serves open models on fast inference hardware with an
OpenAI-compatible API. Think of two different restaurants that both accept the same order form.

**2. Why it exists.** You pay per token instead of running large models yourself.

**3. Core concepts.** Base URL, API key, model name, rate limits and free-tier quotas,
`429` and `503` behaviour, usage reporting.

**4. How Prahari uses it.** `application.yml`: `gemini` at
`https://generativelanguage.googleapis.com/v1beta/openai` (model `gemini-flash-latest` by
default) and `groq` at `https://api.groq.com/openai/v1` (model `openai/gpt-oss-20b`), both
disabled until `GEMINI_ENABLED`/`GROQ_ENABLED` and keys are set. Both go through the same
`OpenAiCompatibleProvider`. Prices are seeded in `V4__security_hardening.sql`. The demo
playground caps real calls per day (`prahari.demo.real-calls-per-day`, 50). Not used: native
Gemini or Groq SDKs, embeddings from providers.

**5. Config.** `GEMINI_ENABLED`, `GEMINI_API_KEY`, `GEMINI_MODEL`, `GROQ_ENABLED`,
`GROQ_API_KEY`, `GROQ_MODEL` (keys only in `.env`, Render or Vercel; never in Git or chat).

**6. Pitfalls and self-check.** Free quotas are small and change often (README); a wrong model
name returns 404, which Prahari treats as its own configuration fault (retryable, then 502).

- Why does adding Groq need no new Java class?
- Why is a 404 from Gemini not reported to the caller as "model not found"?

**7. Learn more.** Google AI for Developers "OpenAI compatibility"; GroqCloud docs "OpenAI compatibility".

### B54. Shell scripts

**1. What it is.** Bash scripts automate command sequences. Think of a written checklist the computer follows.

**2. Why it exists.** Repeatable setup steps.

**3. Core concepts.** `set -euo pipefail` (stop on errors, unset variables and failed pipes), arguments, `curl`, checksums.

**4. How Prahari uses it.** `scripts/fetch-embedding-model.sh` downloads `model.onnx` and
`tokenizer.json`, verifies the model's SHA-256, and skips the download when a valid file
exists. Used locally and in CI.
`scripts/fetch-name-model.sh` does the same for the name model. `scripts/build-user-guide-pdf.sh`
prints the user guide to PDF. `scripts/build-docs-bundle.py` (Python) builds the docs bundle that
Ask Prahari searches.

**5. Commands.** `scripts/fetch-embedding-model.sh` (default destination `backend/models/all-MiniLM-L6-v2`).

**6. Pitfalls and self-check.** Scripts without `set -e` continue after failures.

- Why verify a checksum on a file downloaded over HTTPS?

**7. Learn more.** GNU Bash manual; "ShellCheck" wiki.

---

# Wrap-up

## Suggested learning path

Work through these in order. Each step pairs a concept from Part A with the tools from Part B
that implement it, then names the code to read.

| Step | Learn (Part A) | Tools (Part B) | Then read in Prahari |
|---|---|---|---|
| 1 | HTTP, JSON, status codes (§A1), gateways (§A2) | Git and GitHub (B1, B2), Java 21 (B13), Maven (B14) | Clone, build with `./mvnw -B verify`, open `ChatCompletionsController.java` |
| 2 | Chat completions and SSE (§A3) | OpenAI API shape (B52), SSE (B29) | `ServletStreamSink.java`, `GatewayIntegrationTest.streamingRestoresPiiAndEndsWithDone` |
| 3 | Spring Boot basics (§A13) | Spring Boot (B15), Jackson (B18), Actuator (B16) | `PrahariGatewayApplication.java`, `PrahariProperties.java`, `application.yml` |
| 4 | Regex and checksums (§A6) | JUnit/AssertJ (B33), jqwik (B37) | `Checksums.java`, `PiiDetector.java`, `RedactionSession.java`, their tests |
| 5 | Databases (§A11) | PostgreSQL (B20), JdbcClient (B19), Flyway (B22), HikariCP (B23), Docker Compose (B8) | `V1__baseline.sql`, `ApiKeyRepository.java` |
| 6 | Hashing and cache keys (§A5) | BCrypt/HMAC (B28), Caffeine (B24) | `CacheKeys.java`, `ApiKeyService.java` |
| 7 | Embeddings and vector search (§A4) | ONNX/MiniLM (B26), pgvector (B21) | `LocalOnnxEmbeddingProvider.java`, `ResponseCache.lookup`, `CacheRepository.findNearest` |
| 8 | Rate limits, budgets, concurrency (§A8, §A9) | PostgreSQL upserts (B20), Testcontainers (B34) | `RateLimiter.java`, `BudgetService.java`, `ConcurrencyIntegrationTest` |
| 9 | Resilience (§A10) | Resilience4j (B25), WireMock (B35), Gemini/Groq (B53) | `ProviderException.java`, `RoutingService.java`, `OpenAiCompatibleProvider.java` |
| 10 | Security (§A7) | Spring Security (B17), JWT (B27) | `SecurityConfig.java`, `SessionCookieFilter.java`, `AuthController.java` |
| 11 | Observability (§A12) | Micrometer/Prometheus/Grafana (B30) | `GatewayService.finish`, `RequestLogWriter.java`, `LiveEvents.java` |
| 12 | Frontend (§A14) | Node/npm (B41), TypeScript (B42), React (B43), Vite (B44), Tailwind (B45), React Router (B46), TanStack Query (B47), Zod (B48), Recharts (B49) | `lib/api.ts`, `lib/schemas.ts`, `pages/app/KeysPage.tsx`, `hooks/useLiveEvents.ts` |
| 13 | Testing (§A16) | Vitest (B50), oxlint (B51), ArchUnit (B36), JaCoCo (B38), k6 (B39), Python generators (B40) | `ArchitectureTest`, `evals/README.md`, `loadtest/gateway.js` |
| 14 | Deployment and secrets (§A15) | Docker (B7), nginx (B9), Vercel (B10), Render (B11), Neon (B12) | `backend/Dockerfile`, `deploy/`, `frontend/vercel.json` |
| 15 | Working as a team | GitHub Actions (B3), CodeQL (B4), Dependabot (B5), gitleaks (B6) | `.github/workflows/ci.yml`, `CLAUDE.md` |

Then read `03-high-level-design.md` and `04-low-level-design.md`. Every Part B section also has
its own self-check questions.

---

## Self-check questions

Try to answer each before looking at the code. Answers are in the linked sections or files.

1. Why does the gateway return `401` before reading the request body? (§A1, `ChatCompletionsController`)
2. What is the difference between a `429` with code `rate_limit_exceeded` and one with `insufficient_quota`? (§A8)
3. After a streaming response has sent its first chunk, how can the server report an error? (§A3)
4. Two sentences have cosine similarity above 0.99. Can they still need different answers? Give an example. (§A4)
5. Name four request properties that must be part of a chat cache key. (§A5, `CacheKeys.OUTPUT_PARAMS`)
6. Why does a 12-digit order number usually not get masked as an Aadhaar number? (§A6)
7. Why is HMAC-SHA-256 acceptable for API keys when passwords need BCrypt? (§A7)
8. What attack does the `X-XSRF-TOKEN` header prevent, and why can't an attacker's site send it? (§A7)
9. Write the token-bucket refill formula. What does `Retry-After` equal when a request is rejected? (§A8)
10. Show how two concurrent requests could overspend a budget with "read, check, write". How does one SQL `UPDATE ... WHERE` fix it? (§A9)
11. Why should a `400` from a provider not trigger fallback or count against the circuit breaker? (§A10)
12. Why must Render's health check use liveness, not readiness? (§A12, `deploy/render.yaml`)
13. What does a Java record generate for you? (§A13)
14. Why does the frontend parse every response with Zod even though TypeScript has types? (§A14)
15. Why does the ONNX embedding run on platform threads instead of the request's virtual thread? (§A9, `LocalOnnxEmbeddingProvider`)
16. What is the difference between precision and recall in the PII eval? (§A16)
