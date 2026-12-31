# Questionnaire — Prahari AI

Common questions about how Prahari works and why it is built this way, with short answers. Each answer names the files behind it, so you can check the claim in the code.

## 1. Overview

Teams that ship GenAI features hit three problems: the bill grows because the same questions are paid for again and again, users paste personal data such as Aadhaar numbers into prompts that go to a third-party model, and when the provider has an outage the feature goes down.

Prahari AI is an OpenAI-compatible gateway in Java 21 and Spring Boot that handles all three at one point. Teams change only the base URL. Every request runs through an ordered pipeline: API-key auth, a PostgreSQL token-bucket rate limiter, Indian PII redaction with checksum validation, an exact and semantic cache on pgvector, a budget hold, then provider routing with circuit breakers and fallback.

Two parts are worth a closer look. First, the semantic cache has an entity guard: embeddings rate "transfer ₹500 to Ravi" and "transfer ₹5000 to Ravi" at a similarity above 0.99, so a plain semantic cache would return the wrong answer. Prahari compares amounts, names, dates and IDs before serving a hit, plus a content check for swapped words. Measured at threshold 0.90, the false-hit rate drops from 48.1% to 0% on 216 must-miss pairs, and it is 4.8% (1 of 21) on a held-out set that was never used for tuning. Second, budgets use reserve-then-settle with one conditional SQL update, so concurrent requests cannot overspend.

It has a React dashboard and a live demo on a free-tier deployment. The design rule throughout: the LLM proposes, deterministic code decides.

## 2. Code tour: follow one request

Open the files in this order.

1. **Entry.** `gateway/web/ChatCompletionsController.chatCompletions` creates a request ID, authenticates **before** parsing the body (`ApiKeyService.authenticate`), parses JSON, reads the three optional request headers (cache control, PII mode, show redacted), and calls `GatewayService.handle`.
2. **Auth.** `tenancy/ApiKeyService.authenticate`: length and prefix check, HMAC of the presented key, Caffeine cache by hash, else `findByPrefix` + `MessageDigest.isEqual`. Returns `ApiKeyPrincipal` with the policy.
3. **Pipeline.** `gateway/GatewayService.handle`: each stage is wrapped in `ctx.time(...)`. Section 2 of ARCHITECTURE.md explains why the stages run in this order.
4. **Rate limit.** `ratelimit/RateLimiter.tryAcquire`: a single upsert. Refill, check and take happen under one row lock.
5. **PII.** `GatewayService.redact` → `pii/RedactionSession.redact` → `pii/PiiDetector.detect` (regex + `Checksums.verhoeffValid`/`luhnValid`, overlap resolution).
6. **Cache.** `cache/CacheKeys.of` (scope vs exact), `cache/ResponseCache.lookup` (exact, then `findNearest` with pgvector filtered by tenant, scope and embedding model, then `EntityFingerprint.of` comparison and `ContentGuard.conflicts`).
7. **Budget.** `budget/BudgetService.reserve` → `holdOn`: the conditional update.
8. **Routing.** `provider/RoutingService.execute`: breaker permission, call, classify `ProviderException`, fall back or return. For streams, `RoutingService.stream` primes the first chunk.
9. **Streaming.** `GatewayService.callStreaming`: per-choice `StreamingRestorer` (and per tool call for streamed arguments), usage chunk handling, mid-stream error, client disconnect. Upstream waits are bounded in `OpenAiCompatibleProvider` (30 s idle, 5 min total).
10. **Finish.** `GatewayService.finish`: Micrometer metrics, `RequestLogWriter.submit`, `LiveEvents.publish`.
11. **See it live.** Demo page → outage scenario → dashboard request detail with the stage waterfall and attempts.

## 3. Questions and answers

**System design and scale**

1. **Why a gateway and not a library?** One place to enforce policy across languages and teams; keys, budgets and logs are central. A library needs every team to upgrade and cannot enforce spend limits across services.
2. **How would it scale to 10,000 requests per second?** The gateway is stateless apart from Caffeine caches, so scale horizontally behind a load balancer. The first limits are PostgreSQL writes: two rate-limit upserts, budget reserve and settle, and log batches per request. Move rate limiting to Redis with Lua, keep budgets in Postgres but batch settlements or shard by key, move request logs to a queue (Kafka) feeding an OLAP store (ClickHouse/BigQuery), and run embeddings on a separate pool or GPU service.
3. **What breaks first under load?** Database connections and hot rows: every request for one key updates the same `rate_limit_buckets` and `budget_periods` rows. Then CPU for ONNX embeddings on cache misses. The k6 load test shows which comes first (see README results).
4. **Why PostgreSQL and not Redis for rate limits?** Zero extra infrastructure on free tiers, atomic and correct across instances, and fast enough at this scale. ADR-0006 documents the point at which to switch.
5. **Why pgvector and not a vector database?** One store for relational data and vectors, transactions across both, HNSW index, and Neon supports it free. A dedicated store makes sense at tens of millions of vectors or for heavy filtering.
6. **Why virtual threads and not WebFlux?** The workload is I/O wait. Virtual threads give WebFlux-like concurrency with plain blocking code that is easier to debug (ADR-0001).

**Caching**

7. **How does the semantic cache avoid returning wrong answers?** Same tenant, same scope (system prompt, history, output parameters), same embedding model, similarity above threshold, an identical entity fingerprint (numbers bound to their scale, unit and currency; names, dates, IDs, negations, polar words; order kept within each kind), *and* no conflict from the content guard (a shared word with a different neighbour, or a cached answer that names someone not in the new prompt). A refused near-match is recorded as `guard_blocked`.
8. **What can still go wrong?** Lowercase names and meaning carried by a single unpaired word: the held-out set's one false hit is "Mark the invoice as paid" vs "as unpaid". The threshold is a further defence, and the eval set measures false hits on data that was not used for tuning.
9. **How is the cache invalidated?** TTL per policy (default 24 h), purge the whole tenant from the dashboard (Policies page) or one key through the API (`DELETE /api/v1/cache?keyId=`), and the scope hash means changing a system prompt naturally misses old entries. No event-based invalidation; for a support bot, TTL plus manual purge is enough.
10. **Why not cache when temperature is high?** The caller asked for variety; serving the same answer would change behaviour. Tools, `n > 1`, logprobs and non-text content are also excluded, and so are prompts longer than the embedder's 128 tokens for semantic matching (exact-only), because truncation would ignore the tail.
11. **How is one cache entry served to both streaming and non-streaming callers?** It stores a neutral `CachedCompletion` (text, finish reason, usage), and the gateway rebuilds either a JSON response or SSE chunks.

**PII**

12. **How are false positives limited?** Checksums: Verhoeff for Aadhaar rejects about 90% of random 12-digit numbers; Luhn for cards; PAN's fourth character must be a valid holder type; a GSTIN must pass its mod-36 check character; lookarounds stop matches inside longer digit runs. The PII eval found 0 false detections on 150 generated look-alikes and 12 hand-written ones.
13. **And false negatives?** Matching runs on a folded copy of the text, so Devanagari or fullwidth digits, non-breaking spaces and Unicode dashes are still caught. Regexes still miss unusual formats (Aadhaar written with dots, numbers in words), account numbers without a label, addresses without a PIN code or without a listed address word, credentials unless the policy turns on the opt-in `SECRET` type (ADR-0017), and names unless the opt-in name model is on. The PII eval reports recall per type, on a dev set and on a hand-written held-out set. Names need a model: distilbert-NER (66 MB, int8) runs in-process when the operator sets `PRAHARI_PII_NAMES_ENABLED=true` and a policy includes `PERSON`. On a held-out set written before any model was tried it found 28 of 31 names with one false detection; it misses some initials, rare regional names and all-lowercase names. It is off by default because it adds about 110 MB on the 512 MB host and about 0.4 s per message, and if it is not ready the request gets a 503 instead of going out unmasked (ADR-0015).
14. **How does restore work in streams?** A placeholder can be split across chunks. `StreamingRestorer` holds back any tail that could still become a placeholder (at most 15 characters; the longest placeholder, `[AADHAAR_999999]`, is 16) and flushes on finish. A jqwik property test checks that any chunking gives the same output.
15. **What if the model rewrites a placeholder?** An unknown or modified placeholder is left as is, so data is never wrongly inserted. The simulated provider echoes them; real models mostly preserve bracketed tokens. And if a *user* types `[PHONE_1]`, it is neutralised with a zero-width space before detection, so it can never be restored into someone else's number.
16. **How are bank accounts and addresses found when they have no fixed shape?** An account number is only masked right after a label ("a/c no.", "account number is", "khata number"), because an unlabelled 9–18 digit run is more often an order or ticket number. An address is anchored on its 6-digit PIN code: the detector walks back over short comma-separated segments and starts at the earliest one with an address word or a numbered unit such as "Flat 302". Function words between the start and the PIN code ("revenue grew to 122001") reject the match. See ADR-0013.
17. **Can a tenant mask its own sensitive words?** Yes. A policy has a deny-list of up to 100 terms, such as a client or project name. They are masked as `[CUSTOM_n]`, as whole words and in any case, and they are quoted so a term can never act as a regular expression.
18. **Where could PII leak?** Not in cache or logs (redacted; a policy that masks less than everything bypasses the cache if PII remains), not in metrics (counts only), not in error messages (types only for `BLOCK`; database driver detail is off), not in live dashboard events (no text at all). Tool-call arguments are redacted too. The restore map is request-scoped memory.

**Money and reliability**

19. **How do budgets stay correct under concurrency?** Reserve with `UPDATE ... WHERE spent + reserved + amount <= limit RETURNING id`. The row lock serializes competitors; no read-then-write race (ADR-0005).
20. **How accurate is cost accounting?** Exact when the provider reports usage; estimated (characters / 4) when it does not, and marked as estimated. Prices are list prices from `model_pricing`, converted at a configured INR rate.
21. **What happens if the gateway crashes mid-request?** The budget hold stays in `budget_reservations`; a sweeper releases it after 15 minutes (well above the 5-minute stream limit). If a slow request settles after the sweep, its actual cost is still charged. Queued logs are lost (accepted, ADR-0012).
22. **When does it fall back to another provider?** Only on retryable errors and only before the first streamed chunk. Retryable: timeouts (including 30 s stream idle and 5 min total), connection failures, 408, 429, 5xx, invalid bodies or chunks, and 401/402/403/404, because those mean the gateway's own provider key, billing or model name is wrong, not the caller's request. Other 4xx (400, 413, 422) are the request's fault and are returned at once without tripping the breaker. If every provider fails: 503 with `Retry-After`, or 502 when the failures point to the gateway's own provider configuration.
23. **Why a circuit breaker if there is already a fallback?** Without it, every request first waits for the failing provider to time out. With it, an open circuit is skipped instantly.

**Security and multi-tenancy**

24. **How are API keys stored?** HMAC-SHA-256 with a server pepper, plus a lookup prefix; constant-time comparison; shown once. Fast hashing is fine because keys are 190-bit random, unlike passwords.
25. **How is tenant isolation enforced?** The tenant ID always comes from the authenticated key or session, never from the request, and every query filters by it. Integration tests try cross-tenant reads. Row-level security would be the next hardening step.
26. **How does dashboard auth work?** JWT in an httpOnly SameSite=Strict cookie, CSRF token for every write including login and demo sign-in, single origin through Vercel rewrites, role checks with `@PreAuthorize`; the public demo login is read-only. Sessions are revocable through a token version checked against the database on each request.

**Testing**

27. **How is it tested?** Unit and property tests for detectors, checksums and the streaming restorer (jqwik checks every chunk split); WireMock contract tests for provider errors and SSE parsing; Testcontainers integration tests with real PostgreSQL + pgvector, including a 100-thread budget race; ArchUnit layering rules; evals for cache safety and PII accuracy; k6 for throughput and overhead.

**Hardening (PR #15)**

28. **How does it get the real client IP behind proxies, and why does it matter?** Rate limits for login and the demo are keyed by IP. `X-Forwarded-For` is a list that the client can pre-fill, and Spring's forwarded-header support trusts the leftmost (client-controlled) entry. So that support is turned off (`server.forward-headers-strategy: none`), and `ClientIpResolver` takes the n-th entry from the right, where n is the number of trusted proxies (`prahari.network.trusted-proxy-hops`, default 1; 4 in production, read from the admin-only `/api/v1/network-check`), validated as an IP; otherwise the TCP peer. A test sends spoofed headers and checks the limit still applies.
29. **What stops a production deploy with weak secrets?** `SecretsCheck` runs at start-up. It rejects a missing JWT secret or pepper, the published local defaults, anything containing `change-me`, values shorter than 32 bytes, and using the same value for both. With `PRAHARI_SECURE_COOKIES=true` (production) it refuses to start: fail closed. Locally it only warns.
30. **JWTs are stateless. How is a session revoked?** Each token carries a token version (`tv`). `SessionCookieFilter` compares it with `users.token_version` and reads the current role and tenant from the database (cached 10 s), so a demoted user loses rights within seconds. Logout and password changes bump the version, which kills every copied cookie. Failed logins are also limited per account (5/min across all IPs), not only per IP.
31. **What changed in the cache guard after review, and how do we know it helped?** The fingerprint was a sorted set, so "from Ravi to Amit" equalled the reverse, and "5 lakh" equalled "5 crore". Now parts keep their order within a kind, scale/unit/currency words bind to their number, polar words are captured, and a content guard catches swapped modifiers ("shipping policy" vs "return policy"). Those cases were added to the eval set, and a separate held-out set is never used for tuning: 0% false hits on 216 must-miss pairs, and 4.8% (1 of 21) on the held-out set. The README reports the held-out number because the tuned number is optimistic by construction.
32. **How is a slow dashboard kept from slowing the gateway?** `LiveEvents.publish` only offers to per-subscriber bounded queues (64 events) and never touches the network. Each subscriber has its own virtual thread that writes to its SSE connection; if it stalls, only its own events are dropped and counted. A tenant can open at most 20 streams, a 25 s heartbeat detects dead connections, and all streams close before graceful shutdown so they cannot block it.
33. **How does a Java app with an ONNX model fit in 512 MB?** The heap is only part of it: native ONNX memory, metaspace, code cache and thread stacks add up. The first deploy was killed at startup: Spring AI's wrapper read the ~90 MB model into the heap, built the ONNX graph from that copy, and pooled with DJL NDArrays, which loads the PyTorch engine. At Render's 0.1 CPU that crossed 512 MB. The fix calls ONNX Runtime directly: the session is created from the file path (the model never enters the heap), with one thread, no CPU arena and no memory-pattern cache, and mean pooling is a few lines of Java. Embeddings are identical (cosine 1.0 on a reference set). The heap then dropped from 60% to 45%, with G1 periodic collection, capped metaspace, code cache and direct memory, the C1 compiler only, two malloc arenas, and exit on OOM. Measured in a 512 MB, 0.1 CPU container: about 335 MB peak at startup and 305 MB after demo traffic. ONNX calls also run on platform threads so a pinned native call cannot stall the virtual-thread carriers.

34. **How does Ask Prahari find the right section, and how good is it?** Hybrid search over about 800 documentation chunks held in memory: Lucene BM25 for exact terms such as `insufficient_quota`, MiniLM vectors for paraphrases, fused by reciprocal rank so no score calibration is needed. PostgreSQL full-text search was the first plan, but its ranking has no inverse document frequency, so words on every page count as much as rare ones. On a held-out set of 30 questions written before the search code, a section holding the answer is in the top 5 for 80.0% of questions. Meaning alone scored 90.0% there, which is three questions and within noise; hybrid stays because keywords catch identifiers. Vectors are stored in `doc_embeddings` by text hash, so a restart re-embeds nothing (ADR-0014).
35. **How do you stop the docs assistant from making things up?** It answers only from six numbered sections and must cite each statement. Citation numbers that name no source are removed, an answer without a valid citation is not shown, and the model must reply `NOT_IN_DOCS` when the sources do not answer. Questions far from every section (cosine similarity below 0.25 with MiniLM) never reach the model. Every case without an answer still shows the matching sections and says why.
36. **Why does the assistant call its model through Prahari instead of directly?** It is an LLM app like any customer's, so it uses the `docs-bot` key: the call is masked, cached, rate limited, budgeted and logged, and it appears in the demo dashboard. The answer panel shows the gateway's request ID, cache outcome and provider.

**Alternatives**

37. **Doesn't this already exist?** Yes. LLM gateways are an established category, and Prahari does not claim to be first. Mature options, as of December 2026 (check their current docs, features move fast):
    - **LiteLLM** (open source, Python): one OpenAI-style API for many providers, virtual keys with budgets per key, user and team, fallbacks, exact and semantic caching (Redis, Valkey or Qdrant), and PII masking through Microsoft Presidio.
    - **Portkey** (open-source gateway plus a hosted product): routing, retries, fallbacks, caching and guardrails; semantic caching and PII redaction are documented as parts of the hosted product.
    - **Kong AI Gateway** (plugins for Kong Gateway): an AI Semantic Cache plugin and an AI Sanitizer plugin for PII, which needs Kong's AI license and a separate anonymizer service.
    - **Cloudflare AI Gateway** (hosted): caching of identical requests, rate limits, retries and model fallbacks, guardrails for harmful content, logs and analytics.
    - Single-purpose tools: GPTCache (semantic cache), Microsoft Presidio (PII detection), LLM Guard, Lakera and NeMo Guardrails (prompt safety).

    They support far more providers, have years of production use, and offer team management and SSO. Prahari is a focused build, not a replacement for them.
38. **Then what does Prahari do differently?** It goes deep on two problems that those tools handle generically, and it publishes measurements:
    - **A semantic cache that is safe for money questions.** A similarity threshold alone reused a wrong answer for 48.1% of tricky pairs at 0.90. The entity guard also requires the same amounts (with scale: lakh is not crore), dates, IDs, names and negations: 0 of 216 wrong on the dev set, 1 of 21 on a held-out set never used for tuning.
    - **PII detection built for India.** Aadhaar with the Verhoeff checksum, PAN by holder type (also inside a GSTIN), UPI, IFSC, Indian mobiles, labelled bank accounts and addresses anchored on a PIN code, also in Devanagari or fullwidth digits. General-purpose detectors start from other countries' formats.
    - **Budgets in rupees** that cannot overspend under concurrency (reserve, then settle).
    - **Fail closed by design.** A policy that needs name detection gets a 503 while the model is not ready, never an unmasked request.
    - **Honest numbers.** Every README figure comes from an eval or load test in the repository, with held-out sets written before tuning.

    It also runs at zero hosting cost, with the embedding and name models in-process. Someone choosing a gateway for production today should look at the tools above first; Prahari shows how the hard parts work and how to measure them.

39. **Does Prahari check what the model says, or only the request?** Both, in different ways. Personal data is masked in every message before the call, so the model never sees real values and cannot leak them; Prahari restores them for the user. On top of that, each policy can ban phrases from answers, such as a competitor's name or "guaranteed returns". The output guard masks each one as `[REMOVED]`, or replaces the whole answer with the policy's safe reply and sets `finish_reason: content_filter`. It runs before restore, so a user's own data is never matched, and after the cache store, so each policy guards its own cache hits (ADR-0016).

40. **Why not scan answers for personal data too?** Because input masking already stops the real leak: the model only ever sees placeholders. An answer scan would mostly catch numbers the model invented. Phrases are different: the model can produce a competitor's name or a regulated claim that no user typed.

41. **How does the guard work on a stream if a phrase is split across chunks?** The same way placeholders are restored: it holds back the longest possible match plus one character for the whole-word check, then releases text once it cannot be part of a phrase. A randomised test splits answers at random points and checks the stream gives exactly the same result as guarding the whole answer. Under `REPLACE` the text before the phrase has already gone out, so the stream ends with the safe reply, as OpenAI does with `content_filter`.

## 4. Known limitations

- Rate-limit and budget rows are hot spots for a single very busy key.
- The entity guard is heuristic; it misses lowercase names and meaning in a single unpaired word (1 false hit in 21 on the held-out set).
- PII detection is rules plus checksums. Names need the opt-in model (off on the live demo) and it finds about 9 in 10; addresses need a PIN code and an address word; account numbers need a label. Passwords and keys are an opt-in type and need a label or a known format.
- Revoked keys can stay valid for up to 15 seconds on other instances (principal cache); live events and caches are per instance.
- Request logs can be lost on a crash; they are not used for billing.
- Tokens-per-minute limits are charged with an estimate at admission.
- No OpenTelemetry tracing, no row-level security, no SSO yet.
- The output guard matches the phrases it is given, not paraphrases: "returns are certain" passes a "guaranteed returns" rule. Under `REPLACE`, a streamed answer may show a few sentences before the safe reply.
- Load-test numbers use the simulated provider, so they measure gateway overhead, not end-to-end provider latency.
- Ask Prahari's question sets are small (44 dev and 30 held-out questions) and written by the same author as the docs; written answers need a real model, so they are measured against the deployed backend, not in CI.

## 5. Roadmap

1. Move rate limiting to Redis with a Lua token bucket once load tests show database write latency dominating.
2. Add OpenTelemetry spans per pipeline stage and export to a tracing backend.
3. Replace the proper-noun heuristic with a small NER model and re-run the cache eval.
4. Add PostgreSQL row-level security as a second tenant-isolation layer.
5. Add per-provider bulkheads (stream idle and total timeouts already exist).
6. Add prompt-injection heuristics as another pipeline stage.
7. Rerank Ask Prahari's top sections with a small cross-encoder if memory allows, and grow its held-out question set.
