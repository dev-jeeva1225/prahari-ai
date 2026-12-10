# ADR-0011: Simulated provider and request-scoped fault injection

- Status: Accepted
- Date: 2026-12-10

## Context

Free LLM quotas are small and change often. A public demo and a load test that call real providers would exhaust them within minutes, and outages cannot be produced on demand.

## Decision

Ship `SimulatedProvider`: an in-process provider with realistic latency (about 700 ms primary, 450 ms fallback), token-by-token streaming, usage reporting and deterministic answers that echo PII placeholders. Two instances form the default chain and are labelled as simulated in the UI. Faults are injected per request through `FaultPlan` in `GatewayContext.Overrides`, set only by server-side code (the demo runner and tests), never by a client header. The outage scenario also uses its own circuit-breaker registry, so one visitor's simulated outage never affects another visitor or real traffic.

## Consequences

- Unlimited demo and load testing at zero cost.
- Load-test numbers measure the gateway's own overhead, which is the honest thing to report; provider latency is the simulated value.
- Simulated answers are canned; quality of answers is not what the demo shows.
- Real providers remain available behind a global daily cap.

## Alternatives considered

- **Real providers only:** quota exhausted quickly; outages cannot be shown.
- **Global fault-injection switch:** one visitor would break the demo for everyone.
- **Fault header on the public API:** any caller could degrade service.
