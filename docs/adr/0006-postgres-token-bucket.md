# ADR-0006: Rate limiting with a PostgreSQL token bucket

- Status: Accepted
- Date: 2026-12-10

## Context

Rate limits must hold across gateway instances, so in-memory buckets are not enough. The usual tools are Redis, or Bucket4j with a distributed backend. The deployment targets free tiers, where adding Redis means another service, another account and another failure point.

## Decision

Implement the token bucket as one atomic SQL statement in `RateLimiter`: an `INSERT ... ON CONFLICT DO UPDATE ... WHERE ... RETURNING` that refills by elapsed time, checks and takes tokens under the row lock. No row returned means rejected; a second query computes `Retry-After`. Two buckets per key: requests per minute and tokens per minute. The plan originally named Bucket4j; the hand-written statement replaced it because it is about 20 lines, has no extra dependency, and is easy to explain and test.

## Consequences

- Correct across any number of instances, with no new infrastructure.
- Each request costs two small writes to one hot row per key. That is fine for hundreds of requests per second per key, but it is the first thing to move at higher load.
- The tokens-per-minute bucket is charged with an estimate at admission, not corrected after the response.
- A request that passes the rpm bucket but fails the tpm bucket still used one rpm token.
- **When to move to Redis:** when one key needs more than a few hundred requests per second, or when database write latency starts to dominate gateway overhead in load tests. Then use Redis with a Lua script implementing the same algorithm, or Bucket4j on Redis.

## Alternatives considered

- **Redis + Lua:** faster, standard at scale, but an extra service on day one.
- **Bucket4j with its PostgreSQL backend:** works, but adds a dependency and a serialized blob per bucket for the same result.
- **In-memory per instance:** wrong once there is more than one instance.
