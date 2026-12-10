# ADR-0012: Asynchronous, batched request logging

- Status: Accepted
- Date: 2026-12-10

## Context

Every request produces a log row with timings, tokens, cost and attempts. Writing it synchronously adds a database round trip to every response, and a slow database would slow the gateway.

## Decision

`RequestLogWriter` puts entries in a bounded in-memory queue (10,000). A virtual thread drains it and inserts batches of up to 200 with JDBC batch updates. When the queue is full, new entries are dropped and counted in `prahari_request_logs_dropped_total`. On shutdown the queue is drained.

## Consequences

- No logging latency on the request path; batching cuts database round trips.
- **Trade-off:** entries still in the queue are lost if the process crashes. Request logs are analytics, not the source of truth for money: budgets are settled synchronously in `BudgetService`, so spend is never lost.
- Back pressure is explicit and observable rather than silent slowdown.

## Alternatives considered

- **Synchronous insert:** simplest, but adds latency and couples availability to the database.
- **Transactional outbox or a message broker (Kafka, Pub/Sub):** durable, but more infrastructure than a free-tier deployment justifies. This is the upgrade path if logs ever drive billing.
