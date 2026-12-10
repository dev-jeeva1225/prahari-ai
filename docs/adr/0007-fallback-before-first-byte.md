# ADR-0007: Fall back to another provider only before the first byte

- Status: Accepted
- Date: 2026-12-10

## Context

Failover is easy for non-streaming calls: if the provider fails, call the next one. For streaming, once tokens have been sent to the caller, switching providers would send a second, different answer after part of the first one.

## Decision

`RoutingService.stream` opens the upstream stream and pulls the first chunk before returning. Errors up to and including the first chunk trigger fallback, so a provider that accepts the request and then fails immediately is still replaced. After the response is committed, an upstream failure ends the stream with an SSE `error` event and `[DONE]`.

## Consequences

- No duplicated or spliced answers.
- The caller sees the first token slightly later (one chunk is buffered), which is negligible.
- Mid-stream failures are visible to the caller and must be retried by the client.

## Alternatives considered

- **Commit headers immediately:** lower time-to-first-byte by milliseconds, but no fallback for providers that fail right after accepting.
- **Restart the stream on another provider and hide the first part:** impossible once bytes are sent.
