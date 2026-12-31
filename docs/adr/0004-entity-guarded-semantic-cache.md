# ADR-0004: Entity-guarded semantic cache

- Status: Accepted
- Date: 2026-12-10

## Context

A semantic cache serves a stored answer when a new prompt is similar enough to an old one. Sentence embeddings capture topic and wording, not exact values. With all-MiniLM-L6-v2, "Please transfer ₹500 to Ravi today" and "Please transfer ₹5000 to Ravi today" have cosine similarity above 0.99. Any threshold low enough to catch real paraphrases also serves the ₹500 answer to the ₹5000 request. In finance or support flows, that is a correctness bug, not a cache miss.

## Decision

Require these conditions for a semantic hit: similarity above the policy threshold (default 0.90) **and** an equal entity fingerprint (`EntityFingerprint`) **and**, since PR #15, no conflict found by `ContentGuard`. The fingerprint lists numbers, IDs, PII placeholders, URLs, emails, time words, negations and likely proper nouns (and, since PR #15, currencies, scale and unit words, polar words and acronyms), grouped by kind with order kept within a kind. Lookups are also limited to the same tenant and the same scope (model, history, output parameters). A refused near-match is recorded as `guard_blocked`, visible in headers, logs and metrics.

### Update (2026-12, PR #15)

A review found near-duplicates the first fingerprint let through. Changes, and why:

- **Order within a kind.** The fingerprint was a sorted set, so "from Ravi to Amit" equalled "from Amit to Ravi" and 03/04 equalled 04/03. Parts are now grouped by kind and keep their order inside a kind.
- **Scale, unit and currency binding.** "5 lakh" and "5 crore" had equal fingerprints. Scale words, units after a number and currencies are now bound to their number (`num:5:lakh:inr`), and `₹500` equals `500 rupees`.
- **Polar words and acronyms.** Pairs like `enable`/`disable` and all-caps terms are now captured.
- **Content guard.** `ContentGuard` refuses a candidate when a shared word has a different neighbour ("shipping policy" vs "return policy") or when the cached answer names someone missing from the new prompt.
- **Safer lookup.** Candidates must come from the same embedding model (`embedding_model` column); prompts over 128 tokens are exact-only because the embedder would truncate them; HNSW iterative scan is used on pgvector 0.8+.

Measured after the change (`evals/results/cache-eval.md`): at 0.90 the guarded false-hit rate is 0% on 216 must-miss pairs (48.1% without the guard), with 71.4% of true paraphrases served (74.6% without). On a held-out set never used for tuning: 4.8% false hits (1 of 21) and 60.0% paraphrase hits.

### Update (2026-12-31): signs, clock times, sources, other digits

A code review found more pairs with equal fingerprints. The fingerprint now also reads:

- **Digits of other scripts.** `₹५००` and `₹५०००` had no number at all.
- **`am` and `pm`** after a number.
- **Comparison and arithmetic signs** right before a number.
- **What `from` refers to.** Lowercase words such as "savings" were not captured, so a swapped source and target looked equal. `to` is not recorded: it mostly starts a verb ("how to reset"), which would split paraphrases.

The cache key now covers every request field except a short list of neutral ones. Before, it listed known parameters, and a provider's own parameter was ignored. Migration V9 empties the cache, because old entries lack these details.

The eval results did not change: 0% false hits on the 216 must-miss pairs and 71.4% of paraphrases served at 0.90. The set has no pairs for the new cases; unit tests cover them.

## Consequences

- The common dangerous near-duplicates (amounts, dates, names, order IDs, "can" vs "can't") never share answers.
- Some valid paraphrases miss, for example when one mentions a name and the other does not. That is the safe failure direction.
- The guard is heuristic: lowercase names and meaning carried by an unpaired word are not caught (the held-out set's one false hit is "Mark the invoice as paid" vs "as unpaid"). Common antonym pairs (`enable`/`disable`, `credit`/`debit`, ...) are caught since PR #15. The threshold remains a further defence, and the eval set measures both false hits and missed hits.
- Exact hits skip the guard because identical text has identical entities.

## Alternatives considered

- **Higher threshold only (0.98+):** still fails on the ₹500/₹5000 case (similarity above 0.99) while losing most paraphrases.
- **LLM judge per candidate:** accurate but adds a model call to every lookup, defeating the purpose of a cache.
- **NER model:** better names and entities, but another model to host on a 512 MB free instance.
