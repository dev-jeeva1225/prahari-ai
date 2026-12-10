# ADR-0012: Asynchronous, batched request logging

- Status: Accepted
- Date: 2026-12-10

## Context

Every request produces a log row with timings, tokens, cost and attempts. Writing it synchronously adds a database round trip to every response, and a slow database would slow the gateway.

## Decision

`RequestLogWriter` puts entries in a bounded in-memory queue (10,000). A virtual thread drains it and inserts batches of up to 200 with JDBC batch updates. When the queue is full, new entries are dropped and counted in `prahari_request_logs_dropped_total`. On shutdown the queue is drained.

### Update (2026-12, PR #15)

- A failed batch is retried row by row, so one bad row (for example a NUL character, which PostgreSQL rejects) no longer loses the whole batch; NUL characters are also stripped before insert. Failures are counted in `prahari_request_logs_failed_total` and logged without row values.
- The writer is a `SmartLifecycle` bean at phase `DEFAULT_PHASE - 4096`, so it stops after the web server has finished in-flight requests, and it drains the queue on stop. Requests finished during graceful shutdown are still logged.

## Consequences

- No logging latency on the request path; batching cuts database round trips.
- **Trade-off:** entries still in the queue are lost if the process crashes. Request logs are analytics, not the source of truth for money: budgets are settled synchronously in `BudgetService`, so spend is never lost.
- Back pressure is explicit and observable rather than silent slowdown.

## Alternatives considered

- **Synchronous insert:** simplest, but adds latency and couples availability to the database.
- **Transactional outbox or a message broker (Kafka, Pub/Sub):** durable, but more infrastructure than a free-tier deployment justifies. This is the upgrade path if logs ever drive billing.
