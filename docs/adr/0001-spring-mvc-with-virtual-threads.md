# ADR-0001: Spring MVC on virtual threads instead of WebFlux

- Status: Accepted
- Date: 2026-12-10

## Context

The gateway spends most of its time waiting: on PostgreSQL, on embeddings, and above all on LLM providers that take hundreds of milliseconds to tens of seconds. Streaming responses hold a connection open for the whole generation. A thread-per-request server with platform threads would run out of threads under this kind of load. The usual answer is a reactive stack (WebFlux, Reactor).

## Decision

Use Spring MVC with Java 21 virtual threads (`spring.threads.virtual.enabled=true`). Code is plain blocking Java: JDBC calls, `HttpClient.send`, and a pull-based `ProviderStream.next()`. Each request gets a cheap virtual thread, and blocking unmounts it from its carrier thread.

## Consequences

- Code reads top to bottom. The pipeline in `GatewayService.handle` is one method with ordinary try/catch, which is easy to debug and explain.
- Stack traces and MDC logging work normally.
- JDBC (not R2DBC) is fine, and pgvector works through plain SQL.
- Risk: pinning. A virtual thread blocked inside a `synchronized` block pins its carrier. The code avoids `synchronized` on hot paths; Java 24+ removes most pinning cases anyway.
- The JDBC pool (Hikari) is still the real concurrency limit for database work.

## Alternatives considered

- **WebFlux + R2DBC:** non-blocking end to end, but every stage becomes a reactive chain, error handling and debugging are harder, and there is no mature reactive pgvector path. More code for no measured gain at this scale.
- **MVC with a large platform-thread pool:** works up to a few hundred concurrent streams, then memory per thread becomes the limit.
