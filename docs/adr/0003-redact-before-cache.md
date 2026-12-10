# ADR-0003: Redact personal data before the cache

- Status: Accepted
- Date: 2026-12-10

## Context

Both PII redaction and caching look at the prompt. The order matters. If the cache ran first, cache keys, stored prompts and stored responses would contain raw Aadhaar numbers and phone numbers, and the cache table would become a store of personal data.

## Decision

Run PII redaction before any cache work. Cache keys, embeddings, stored prompts and stored responses are all computed from the redacted request. On a hit, the cached (redacted) response is restored with the *current* request's placeholder map.

### Update (2026-12, PR #15)

Two gaps were closed. Tool-call `arguments` (in history and in model answers, including streamed ones) are now redacted and restored like message text. And a policy that does not mask everything (`ALLOW` mode, or only some PII types) could write raw PII into the cache: the gateway now probes the redacted request with all PII types and bypasses the cache if anything is found. A caller-typed placeholder such as `[PHONE_1]` is neutralised before detection, so it can never be restored into another value.

## Consequences

- The cache never contains raw PII.
- Two users who send the same question with different Aadhaar numbers share the same redacted prompt (`... [AADHAAR_1] ...`). Each gets the cached answer restored with their own value, so one user's data is never shown to another.
- Placeholders are numbered per request in order of appearance, so the same sentence redacts to the same text and hits the cache.
- Answers that depended on the actual value (rare for a support bot) could be shared across users. Policies can disable caching per key for such cases.

## Alternatives considered

- **Cache first, redact after:** simpler, but stores personal data and makes cache entries tenant-sensitive in the worst way.
- **Encrypt cache contents:** protects storage, but keys and similarity still depend on raw values, and key management adds complexity.
