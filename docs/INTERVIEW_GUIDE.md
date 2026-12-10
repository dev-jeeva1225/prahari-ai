# Interview Guide — Prahari AI

Personal prep notes. Know every answer here in your own words, and be able to open the file behind each claim.

## 1. Two-minute pitch

"Companies that ship GenAI features hit three problems: the bill grows because the same questions are paid for again and again, users paste personal data like Aadhaar numbers into prompts that go to a third-party model, and when the provider has an outage the feature goes down.

I built Prahari AI, an OpenAI-compatible gateway in Java 21 and Spring Boot that solves all three at one point. Teams change only the base URL. Every request runs through an ordered pipeline: API-key auth, a PostgreSQL token-bucket rate limiter, Indian PII redaction with checksum validation, an exact and semantic cache on pgvector, a budget hold, then provider routing with circuit breakers and fallback.

Two parts I'm proud of. First, the semantic cache has an entity guard: embeddings rate 'transfer ₹500 to Ravi' and 'transfer ₹5000 to Ravi' at 0.996 similarity, so a plain semantic cache would return the wrong answer. Mine compares amounts, names, dates and IDs before serving a hit, and I measured the false-hit rate with and without it. Second, budgets use reserve-then-settle with one conditional SQL update, so concurrent requests cannot overspend.

It has a React dashboard and a live demo on a free-tier deployment, and the theme connects to my work at Bluecopa, where the LLM proposes and deterministic code decides."

## 2. Five-minute walkthrough: follow one request

Open the files in this order.

1. **Entry.** `gateway/web/ChatCompletionsController.chatCompletions` creates a request ID, authenticates **before** parsing the body (`ApiKeyService.authenticate`), parses JSON, reads the two override headers, and calls `GatewayService.handle`.
2. **Auth.** `tenancy/ApiKeyService.authenticate`: length and prefix check, HMAC of the presented key, Caffeine cache by hash, else `findByPrefix` + `MessageDigest.isEqual`. Returns `ApiKeyPrincipal` with the policy.
3. **Pipeline.** `gateway/GatewayService.handle`: each stage is wrapped in `ctx.time(...)`. Point at the order and say why (section 4 of ARCHITECTURE.md).
4. **Rate limit.** `ratelimit/RateLimiter.tryAcquire`: show the single upsert. "Refill, check and take happen under one row lock."
5. **PII.** `GatewayService.redact` → `pii/RedactionSession.redact` → `pii/PiiDetector.detect` (regex + `Checksums.verhoeffValid`/`luhnValid`, overlap resolution).
6. **Cache.** `cache/CacheKeys.of` (scope vs exact), `cache/ResponseCache.lookup` (exact, then `findNearest` with pgvector, then `EntityFingerprint.of` comparison).
7. **Budget.** `budget/BudgetService.reserve` → `holdOn`: the conditional update.
8. **Routing.** `provider/RoutingService.execute`: breaker permission, call, classify `ProviderException`, fall back or return. For streams, `RoutingService.stream` primes the first chunk.
9. **Streaming.** `GatewayService.callStreaming`: per-choice `StreamingRestorer`, usage chunk handling, mid-stream error, client disconnect.
10. **Finish.** `GatewayService.finish`: Micrometer metrics, `RequestLogWriter.submit`, `LiveEvents.publish`.
11. **Show it live.** Demo page → outage scenario → dashboard request detail with the stage waterfall and attempts.

## 3. Likely questions with short answers

**System design and scale**

1. **Why a gateway and not a library?** One place to enforce policy across languages and teams; keys, budgets and logs are central. A library needs every team to upgrade and cannot enforce spend limits across services.
2. **How would you scale to 10,000 requests per second?** The gateway is stateless apart from Caffeine caches, so scale horizontally behind a load balancer. The first limits are PostgreSQL writes: two rate-limit upserts, budget reserve and settle, and log batches per request. Move rate limiting to Redis with Lua, keep budgets in Postgres but batch settlements or shard by key, move request logs to a queue (Kafka) feeding an OLAP store (ClickHouse/BigQuery), and run embeddings on a separate pool or GPU service.
3. **What breaks first under load?** Database connections and hot rows: every request for one key updates the same `rate_limit_buckets` and `budget_periods` rows. Then CPU for ONNX embeddings on cache misses. The load test with k6 shows which comes first (see README results).
4. **Why PostgreSQL and not Redis for rate limits?** Zero extra infrastructure on free tiers, atomic and correct across instances, and fast enough at this scale. I documented the switch point in ADR-0006.
5. **Why pgvector and not a vector database?** One store for relational data and vectors, transactions across both, HNSW index, and Neon supports it free. A dedicated store makes sense at tens of millions of vectors or for heavy filtering.
6. **Why virtual threads and not WebFlux?** The workload is I/O wait. Virtual threads give WebFlux-like concurrency with plain blocking code that is easier to debug (ADR-0001).

**Caching**

7. **How do you stop the semantic cache from returning wrong answers?** Same tenant, same scope (system prompt, history, output parameters), similarity above threshold, *and* identical entity fingerprint. A near-match with different entities is recorded as `guard_blocked`.
8. **What can still go wrong?** Lowercase names, antonyms, meaning carried by words the fingerprint ignores. The threshold is the second defence, and the eval set measures false hits.
9. **How do you invalidate the cache?** TTL per policy (default 24 h), purge by key or tenant from the dashboard, and the scope hash means changing a system prompt naturally misses old entries. No event-based invalidation; for a support bot, TTL plus manual purge is enough.
10. **Why not cache when temperature is high?** The caller asked for variety; serving the same answer would change behaviour. Tools, `n > 1` and logprobs are also excluded.
11. **How is one cache entry served to both streaming and non-streaming callers?** It stores a neutral `CachedCompletion` (text, finish reason, usage), and the gateway rebuilds either a JSON response or SSE chunks.

**PII**

12. **How do you limit false positives?** Checksums: Verhoeff for Aadhaar rejects about 90% of random 12-digit numbers; Luhn for cards; PAN's fourth character must be a valid holder type; lookarounds stop matches inside longer digit runs.
13. **And false negatives?** Regexes miss unusual formats (Aadhaar written with dots, numbers in words) and do not cover names or addresses. The PII eval reports recall per type. An NER model would be the next step.
14. **How does restore work in streams?** A placeholder can be split across chunks. `StreamingRestorer` holds back any tail that could still become a placeholder (at most 13 characters) and flushes on finish.
15. **What if the model rewrites a placeholder?** An unknown or modified placeholder is left as is, so data is never wrongly inserted. The simulated provider echoes them; real models mostly preserve bracketed tokens.
16. **Where could PII leak?** Not in cache or logs (redacted), not in metrics (counts only), not in error messages (types only for `BLOCK`). The restore map is request-scoped memory.

**Money and reliability**

17. **How do budgets stay correct under concurrency?** Reserve with `UPDATE ... WHERE spent + reserved + amount <= limit RETURNING id`. The row lock serializes competitors; no read-then-write race (ADR-0005).
18. **How accurate is cost accounting?** Exact when the provider reports usage; estimated (characters / 4) when it does not, and marked as estimated. Prices are list prices from `model_pricing`, converted at a configured INR rate.
19. **What happens if the gateway crashes mid-request?** The budget hold stays in `budget_reservations`; a sweeper releases it after 10 minutes. Queued logs are lost (accepted, ADR-0012).
20. **When do you fall back to another provider?** Only on retryable errors (timeouts, 429, 5xx, connection) and only before the first streamed chunk. 4xx errors are the caller's fault and are returned at once without tripping the breaker.
21. **Why a circuit breaker if you already fall back?** Without it, every request first waits for the failing provider to time out. With it, an open circuit is skipped instantly.

**Security and multi-tenancy**

22. **How are API keys stored?** HMAC-SHA-256 with a server pepper, plus a lookup prefix; constant-time comparison; shown once. Fast hashing is fine because keys are 190-bit random, unlike passwords.
23. **How is tenant isolation enforced?** The tenant ID always comes from the authenticated key or session, never from the request, and every query filters by it. Integration tests try cross-tenant reads. Row-level security would be the next hardening step.
24. **How does dashboard auth work?** JWT in an httpOnly SameSite=Strict cookie, CSRF token for writes, single origin through Vercel rewrites, role checks with `@PreAuthorize`; the public demo login is read-only.

**Testing**

25. **How did you test it?** Unit and property tests for detectors, checksums and the streaming restorer (jqwik checks every chunk split); WireMock contract tests for provider errors and SSE parsing; Testcontainers integration tests with real PostgreSQL + pgvector, including a 100-thread budget race; ArchUnit layering rules; evals for cache safety and PII accuracy; k6 for throughput and overhead.

## 4. Known limitations (say these before they are found)

- Rate-limit and budget rows are hot spots for a single very busy key.
- The entity guard is heuristic; it misses lowercase names and antonyms.
- PII detection is regex plus checksums; no names or addresses.
- No idle timeout between stream chunks.
- Revoked keys can stay valid for up to 30 seconds on other instances (principal cache).
- Request logs can be lost on a crash; they are not used for billing.
- Tokens-per-minute limits are charged with an estimate at admission.
- No OpenTelemetry tracing, no row-level security, no SSO yet.
- Load-test numbers use the simulated provider, so they measure gateway overhead, not end-to-end provider latency.

## 5. What I would do next

1. Move rate limiting to Redis with a Lua token bucket once load tests show database write latency dominating.
2. Add OpenTelemetry spans per pipeline stage and export to a tracing backend.
3. Replace the proper-noun heuristic with a small NER model and re-run the cache eval.
4. Add PostgreSQL row-level security as a second tenant-isolation layer.
5. Add a stream idle timeout and per-provider bulkheads.
6. Add prompt-injection heuristics as another pipeline stage.
