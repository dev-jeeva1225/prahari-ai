# ADR-0005: Reserve-then-settle budgets with conditional updates

- Status: Accepted
- Date: 2026-12-10

## Context

Budgets must hold under concurrency. A naive check-then-spend (read spent, compare to limit, call provider, add cost) lets 100 parallel requests all pass the check before any of them records its cost. The real cost of a call is only known after the response, from reported token usage.

## Decision

Use the card-authorization pattern. Before the call, reserve an estimated cost with one conditional `UPDATE ... SET reserved = reserved + :amount WHERE spent + reserved + :amount <= limit RETURNING id` per period. After the call, settle: release the hold and add the actual cost. On errors, release. Track open holds in `budget_reservations` so a sweeper can release holds left by crashed requests after 15 minutes (10 minutes before PR #15).

### Update (2026-12, PR #15)

- **Sweeper age 10 → 15 minutes.** Streams can now last up to 5 minutes, and 15 minutes leaves a wide margin, so a live request's hold is never released early.
- **Settle after a sweep still charges.** Settle deletes the reservation row first; if the sweeper already released the hold, settle subtracts nothing but still adds the actual cost, so slow requests are never free.
- **Removing a limit keeps spend**, so removing and re-adding a limit cannot reset a budget; **rotating a key carries spend over** to the new key.
- **Unpriced real models are charged a default price** (USD 1.00 in / 5.00 out per million tokens) instead of zero.

## Consequences

- No overspend under concurrency, without explicit locks or `SELECT ... FOR UPDATE`: the row lock of the single update serializes competing requests.
- Daily and monthly holds are taken in one transaction; failing either rolls back both.
- Estimates use `max_tokens` (or 512) for completion, so holds are conservative. A request can still settle slightly above its hold; actual spend may overshoot a limit by at most one request's difference.
- Cache hits never touch the budget.

## Alternatives considered

- **Check then spend:** races under load.
- **Serializable transactions or advisory locks around the whole call:** correct but holds locks for the length of an LLM call.
- **Post-paid accounting only:** simple, but cannot stop spend in real time.
