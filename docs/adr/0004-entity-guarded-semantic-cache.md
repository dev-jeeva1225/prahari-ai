# ADR-0004: Entity-guarded semantic cache

- Status: Accepted
- Date: 2026-12-10

## Context

A semantic cache serves a stored answer when a new prompt is similar enough to an old one. Sentence embeddings capture topic and wording, not exact values. With all-MiniLM-L6-v2, "Please transfer ₹500 to Ravi today" and "Please transfer ₹5000 to Ravi today" have cosine similarity 0.996. Any threshold low enough to catch real paraphrases also serves the ₹500 answer to the ₹5000 request. In finance or support flows, that is a correctness bug, not a cache miss.

## Decision

Require two conditions for a semantic hit: similarity above the policy threshold (default 0.90) **and** an equal entity fingerprint (`EntityFingerprint`). The fingerprint is a sorted list of numbers, IDs, PII placeholders, URLs, emails, time words, negations and likely proper nouns. Lookups are also limited to the same tenant and the same scope (model, history, output parameters). A refused near-match is recorded as `guard_blocked`, visible in headers, logs and metrics.

## Consequences

- The common dangerous near-duplicates (amounts, dates, names, order IDs, "can" vs "can't") never share answers.
- Some valid paraphrases miss, for example when one mentions a name and the other does not. That is the safe failure direction.
- The guard is heuristic: lowercase names and antonyms are not caught. The threshold remains a second defence, and the eval set measures both false hits and missed hits.
- Exact hits skip the guard because identical text has identical entities.

## Alternatives considered

- **Higher threshold only (0.98+):** still fails on the ₹500/₹5000 case (0.996) while losing most paraphrases.
- **LLM judge per candidate:** accurate but adds a model call to every lookup, defeating the purpose of a cache.
- **NER model:** better names and entities, but another model to host on a 512 MB free instance.
