# ADR-0009: HMAC-hashed API keys with prefix lookup and a short principal cache

- Status: Accepted
- Date: 2026-12-10

## Context

API keys are long-lived bearer secrets. If the database leaks, stored keys must be useless. Verification happens on every request, so it must be fast. Password hashes (BCrypt) are deliberately slow and would add tens of milliseconds per request.

## Decision

Keys look like `pk_live_<8-char lookup id><32-char secret>` with 190 bits of randomness. Store `HMAC-SHA-256(pepper, key)` and the 16-character prefix. Verify by prefix lookup plus `MessageDigest.isEqual` (constant time). Cache verified principals in Caffeine for 15 seconds (30 seconds before PR #15), keyed by the hash, and clear the cache on any key or policy change in this instance, both immediately and again after the transaction commits. Show the full key once, at creation.

### Update (2026-12, PR #15)

The principal cache TTL dropped from 30 s to 15 s to shorten the window in which a revoked key still works on other instances. Eviction now also runs after the transaction commits: before, a request could re-cache the old, still-active row between the eviction and the commit. (Independently of the cache, keys of a suspended tenant fail verification, because the key lookup joins `tenants`.)

## Consequences

- A leaked database does not reveal keys; the pepper lives only in the environment.
- A fast hash is safe here because keys are random and long, unlike passwords.
- Verification is one indexed read, or nothing on a cache hit.
- With several instances, a revoked key may work for up to 15 seconds on other instances. Acceptable for this project; a pub/sub invalidation would close the gap.
- Rotating the pepper invalidates every key, so it must be treated as permanent.

### Update (2026-12-27): reserved built-in names

An admin could create a second active key named `docs-bot` or `demo-support-bot`, and the next start then failed because start-up expected one row. The names are now reserved, start-up takes the oldest active key if duplicates exist, and the key Prahari uses can be rotated but not revoked. The Playground and the hourly budget reset look the key up again after a rotation.

## Alternatives considered

- **BCrypt/Argon2 per request:** secure but slow on the hot path.
- **Plain SHA-256 without pepper:** fine for random keys, but HMAC with a server secret adds defence if the database alone leaks.
- **JWT API keys:** stateless, but revocation needs a deny list anyway.
