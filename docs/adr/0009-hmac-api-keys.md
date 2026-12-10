# ADR-0009: HMAC-hashed API keys with prefix lookup and a short principal cache

- Status: Accepted
- Date: 2026-12-10

## Context

API keys are long-lived bearer secrets. If the database leaks, stored keys must be useless. Verification happens on every request, so it must be fast. Password hashes (BCrypt) are deliberately slow and would add tens of milliseconds per request.

## Decision

Keys look like `pk_live_<8-char lookup id><32-char secret>` with 190 bits of randomness. Store `HMAC-SHA-256(pepper, key)` and the 16-character prefix. Verify by prefix lookup plus `MessageDigest.isEqual` (constant time). Cache verified principals in Caffeine for 30 seconds, keyed by the hash, and clear the cache on any key or policy change in this instance. Show the full key once, at creation.

## Consequences

- A leaked database does not reveal keys; the pepper lives only in the environment.
- A fast hash is safe here because keys are random and long, unlike passwords.
- Verification is one indexed read, or nothing on a cache hit.
- With several instances, a revoked key may work for up to 30 seconds on other instances. Acceptable for this project; a pub/sub invalidation would close the gap.
- Rotating the pepper invalidates every key, so it must be treated as permanent.

## Alternatives considered

- **BCrypt/Argon2 per request:** secure but slow on the hot path.
- **Plain SHA-256 without pepper:** fine for random keys, but HMAC with a server secret adds defence if the database alone leaks.
- **JWT API keys:** stateless, but revocation needs a deny list anyway.
