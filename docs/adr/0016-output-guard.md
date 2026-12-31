# ADR-0016: Output guard for banned phrases in answers

- Status: Accepted
- Date: 2026-12-18

## Context

Prahari checked only the request. Personal data is masked in every message before the provider sees it, so the model cannot leak a value it never received. Scanning answers for personal data would mostly catch numbers the model made up, so it is not worth a stage of its own.

The model can, however, say things no user typed:

- **Competitors.** A fintech support bot recommends another fintech app by name.
- **Regulated claims.** "Guaranteed returns", "risk-free" or "100% safe" in a finance or insurance answer.
- **Internal names.** A codename that reached the model through documents the app sent as context.

The input deny-list (ADR-0013) cannot stop these: the words are not in the request. A company needs a list of phrases the model may not say to its users, and a choice of what happens when it does.

## Decision

**Banned phrases per policy.** A policy has `output_banned_terms` (up to 50 phrases, 2 to 80 characters), an `output_action` and an optional `output_replacement` (up to 500 characters). Matching is whole-word and case-insensitive, runs on folded text (fullwidth letters, odd spaces and dashes count as plain ones), lets the words of a phrase be separated by up to four whitespace characters, and prefers the longest phrase. Phrases are quoted, never read as regular expressions.

**Two actions.**

- `MASK` replaces each phrase with `[REMOVED]` and keeps the rest of the answer. `[REMOVED]` is not a placeholder, so restore leaves it alone.
- `REPLACE` swaps the whole answer for the policy's safe reply (or a short default) and sets `finish_reason: content_filter`, the value OpenAI uses for filtered output, so OpenAI SDKs already handle it.

**Where it runs.** After the cache store and before PII restore:

- *Before restore*, so the guard sees placeholders, never the caller's own restored values. A user's own data is never masked by an output rule. A word followed by `_` and a digit never matches, so a phrase such as "phone" cannot break a placeholder like `[PHONE_1]` and stop it being restored.
- *After the cache store*, so the cache keeps the provider's text. Keys with different policies in one tenant share cache entries; storing one policy's guarded text would apply its rules to the others, and a later policy change would not reach old entries. The guard runs on every cache hit instead, and costs microseconds.

**Streaming.** `StreamingOutputGuard` sits in front of each `StreamingRestorer`. It holds back the longest possible match (a phrase plus its whitespace gaps) and one character of context for the whole-word check, so a phrase split across chunks is still caught. A randomised test checks that the streamed result equals guarding the whole answer for any split. Under `REPLACE` the text before the phrase has already been sent; the stream ends with the safe reply and `content_filter`, and the upstream stream is closed. Tokens for that request are estimated.

**Visibility.** `x-prahari-output-guard: mask=N` or `replace=N` on complete answers and cache hits (a stream's headers are sent before the answer exists). The request log stores `output_guard_action` and `output_guard_hits` (new columns, so the "PII values masked" totals are not inflated), and `response_redacted` holds what the user was shown, before restore. The request detail page shows a badge. Metric: `prahari_output_guard_total{action}`.

### Update (2026-12-31): reasoning, and phrases at the end of a stream

- **Reasoning is dropped.** Some models return their thinking next to the answer (`reasoning`, `reasoning_content`, `reasoning_details`). It could hold a banned phrase that the guard removes from the answer. A policy with banned phrases now removes these fields. Other policies keep the text, with placeholders restored.
- **`REPLACE` at the end.** When a banned phrase was the last text of a stream, the phrase was removed but the safe reply was not sent. The guard now checks the held-back text before it sends the finish chunk.

## Alternatives considered

- **Scan answers for personal data.** Rejected for now: input masking already stops real leaks, so this would mostly catch invented numbers.
- **Reuse the input deny-list for answers.** Rejected: the lists mean different things. Input terms are masked and restored for the user; output phrases must never reach the user. One list would force the same words into both roles.
- **Regular expressions written by tenants.** Rejected: a bad pattern can be slow on every answer (catastrophic backtracking) and is hard to review. Quoted phrases cover the need.
- **Hold the whole streamed answer under `REPLACE`.** Rejected: it removes streaming for every request of that policy to handle a rare case. Ending the stream at the phrase is what OpenAI does with `content_filter`.
- **A model that judges answers against written rules.** Not now: it adds latency and cost to every answer on a free-tier deployment. It is the natural next step if a tenant needs rules that phrases cannot express.

## Consequences

- Companies get a brand-safety and compliance control on answers, set in the dashboard, with no code change in their apps.
- The guard catches the phrases it is given, not paraphrases: "returns are certain" passes a "guaranteed returns" rule. The dashboard says so.
- Under `REPLACE` a streamed answer may show a few sentences before the safe reply.
- Tool-call arguments are not guarded; they go to the app's own tools, not to the user.
