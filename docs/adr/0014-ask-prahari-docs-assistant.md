# ADR-0014: Ask Prahari, a documentation assistant that runs through the gateway

- Status: Accepted
- Date: 2026-12-14

## Context

Prahari's documentation is long: the README, the architecture reference, 14 ADRs, a questionnaire and four `learnings/` chapters. A visitor with one question ("what does the request explorer show?") has to know which page to open.

A docs assistant solves that, and it is also a fair test of the product: it is an LLM app, so it should call its model through Prahari like any customer would. Three constraints shaped it:

- **Answers only from the docs.** Every statement must point to a section the visitor can open. When the docs do not answer, it must say so.
- **Zero cost.** The backend runs on a 512 MB, 0.1-CPU free instance, and the model is a free-tier key with a small daily quota.
- **Useful without a model.** Locally, in CI and when the quota is used up there is no model, so search alone must still help.

## Decision

**Chunks are built at build time and shipped in the jar.** `scripts/build-docs-bundle.py` splits the reader-facing docs into sections of at most 160 words, with the heading path and the GitHub anchor of each, and writes `backend/src/main/resources/ask/docs-chunks.jsonl`. The Render image is built from `backend/` only, so it cannot read `docs/` at runtime; the bundle also means a docs change touches `backend/` and so redeploys the backend. CI runs the script with `--check` and fails when the bundle is out of date.

**Hybrid search in memory.**

- Keywords: Lucene BM25 with the English analyzer, over two fields, the section path and the body. PostgreSQL full-text search was the first plan, but `ts_rank` has no inverse document frequency, so words found on every page ("Prahari", "gateway") count as much as rare ones.
- Meaning: the all-MiniLM-L6-v2 model already used by the semantic cache embeds the section path and the chunk text. About 650 vectors fit in 1 MB, so the search scans them all; an approximate index would only lose recall.
- Fusion: reciprocal rank fusion with K = 60 and no weights. Results are deduplicated to one chunk per section.

**Embeddings are stored, not recomputed.** Embedding every chunk takes minutes on the free instance. A background virtual thread starts after start-up, reads stored vectors from `doc_embeddings` (Flyway V7, keyed by model and a SHA-256 of the embedded text), embeds only new or changed chunks, stores them, and deletes vectors no chunk uses any more. Keyword search works from the first request; a chunk becomes a vector candidate once it has a vector. If the embedder is busy, a search falls back to keywords.

**Written answers go through the gateway.** `AskService` sends the six best sections, numbered, and the question to the model alias `prahari.ask.model` (default `prahari/smart`) with the `docs-bot` API key of the demo tenant. The request is therefore masked, cached, rate limited, budgeted (₹20 a day) and logged like any other, and it shows up in the demo dashboard. The prompt tells the model to cite every statement as `[n]`, to answer in at most 150 words, to reply `NOT_IN_DOCS` when the sources do not answer, and to treat the question and the sources as data.

**The reply is checked before it is shown.** Citation numbers that name no source are removed. An answer with no valid citation is not shown (`UNCITED`). A reply that starts with `NOT_IN_DOCS`, in any spelling, is a refusal; an answer that only mentions the phrase is not.

**Clearly off-topic questions never reach the model.** When the best cosine similarity of any chunk is below 0.25 (chosen on the dev set for MiniLM), the question is treated as off topic. The threshold applies only to MiniLM; the hashing fallback has a different scale.

**There is always an answer to show.** Whenever no written answer is possible, the visitor gets the matching sections and the reason: not in the docs, off topic, no model configured, daily quota used (`prahari.ask.answers-per-day`, default 200), uncited answer, or gateway failure.

**Public, but limited.** `/api/v1/ask/**` needs no login and no CSRF token (it is sessionless, like the demo endpoints). Search and answers are POST requests, so questions, which may hold personal data, never appear in URLs and proxy logs. Searches are limited to 30 per minute per IP, written answers to 6, and all visitors together to 300 per minute.

**Honest measurement.** `evals/ask/questions.jsonl` (44 questions plus 6 off-topic, used for tuning) and `evals/ask/holdout.jsonl` (30 plus 6, written before the search code and never used for tuning). A result counts as relevant when it contains the fact that answers the question, matched by a regular expression, so a copy of the fact on another page also counts. `AskEvalTest` reports Hit@1, Hit@3, Hit@5 and MRR@10 for keywords, meaning and hybrid in `evals/results/ask-eval.md`. `evals/ask/run_answers.py` measures written answers against a running backend with a real model.

## Consequences

- At the time of writing the held-out set gives hybrid search a Hit@5 of 86.7% and an MRR@10 of 0.658; meaning alone scored 90.0% and 0.694. The difference is one question out of 30, within noise for a set this small. Hybrid stays the default because keywords find exact identifiers (`insufficient_quota`, `x-prahari-cache`) that the embedding model blurs. The current numbers are in `evals/results/ask-eval.md`.
- Several ideas did not help on the dev set and were dropped: smaller chunks (90 or 120 words), several embedding windows per chunk, boosting the heading field, weighting either ranking, and adding question words ("how", "what") to the stop words.
- The off-topic threshold is a coarse filter. On the held-out set one in-scope question fell below it and two of six off-topic questions passed it; those reach the model, which then replies `NOT_IN_DOCS`.
- Written answers need a real model. Locally and in CI the assistant only searches, and the written-answer numbers come from a run against the deployed backend.
- Every written answer costs one model call from the shared free quota. Repeated questions are served by Prahari's own cache.
- The repository holds a second copy of the docs text, about 600 KB. Updating docs needs one more command, and CI enforces it.
- Lucene adds about 6.6 MB of jars (core and the English analyzer).
- Measured in a 512 MB, 0.1-CPU container on an empty database (the first deploy): the background thread embedded all 675 chunks in about 11 minutes, while search worked by keywords. Peak cgroup memory was 392 MB (298 MB anonymous); no out-of-memory kill. After a restart the vectors loaded from the database in 7 s with nothing re-embedded, and the peak was 351 MB. Warm searches took about 0.7 s at 0.1 CPU. The index for the whole corpus is a few megabytes of heap.

### Update (2026-12-14): Ask AI, a chat panel on every public page

The first version sat at the top of the docs page, where few visitors look: most land on the home page or the demo. It is now a chat panel on the right of the public pages, labelled **Ask AI** as on most docs sites (kapa.ai, Mintlify, Algolia DocSearch): a header button with the Cmd/Ctrl+K shortcut, a floating launcher, and a card on the docs page all open it. The "written answer" and "sections only" switch is gone: the panel writes an answer when a model is configured and shows the matching sections otherwise, so visitors never pick a mode. Each question is answered on its own (the backend is single-turn), and closing the panel ends the conversation. It never opens by itself, and its code and first API call load only when it opens, so the home page stays as fast as before and a page view does not wake the backend. More visitors means more model calls; the daily cap on written answers (`prahari.ask.answers-per-day`) already bounds the cost.

### Update (2026-12-22): named Juno on the site

"Ask AI" was unclear on a site whose product is an AI gateway: a new visitor could take it for a general chatbot or for the product demo. "Ask Prahari" on the site would read as asking Prahari about itself. The assistant is now named **Juno** there: the header button and the floating launcher both say **Ask Juno about Prahari**, because the name alone tells a new visitor nothing, and the panel subtitle says it is an AI guide that answers from the docs. The feature keeps the name Ask Prahari in the code, configuration and docs. On the landing page's first screen the launcher is hidden on wide screens, so it does not compete with "Run the live demo"; phones and tablets have no header button and always keep it.

### Update (2026-12-24): dock instead of a floating launcher

The floating launcher covered page content and, on wide screens, repeated the header button. It is removed. From the `lg` width up the header button opens Juno; below it, **Ask Juno** sits in the bottom navigation dock, with "Ask Juno about Prahari" as its accessible name. The card on the docs page is removed too: the header button is always in view there.

### Update (2026-12-27): the user guide joins the corpus

The user guide (`frontend/src/content/user-guide.md`, shown at `/guide`) is now a source, so Juno can answer how-to questions. Its citations open the guide on the site; other sources still open on GitHub. The held-out Hit@5 stayed at 86.7% and the MRR@10 went from 0.658 to 0.644. On the dev set the Hit@5 went from 90.9% to 88.6% (one question) and the MRR@10 from 0.633 to 0.703. Nothing in the search was tuned for it.

### Update (2026-12-28): numbers after a documentation refresh

A review of all documentation against the code grew the corpus from 829 to 846 chunks. The held-out Hit@5 went from 86.7% to 83.3% (25 of 30, one question fewer) and the MRR@10 from 0.650 to 0.666. The dev Hit@5 stayed at 88.6%. Search, prompt and threshold are unchanged. One question out of 30 is within noise, so nothing was tuned.

### Update (2026-12-29): stricter answers, tolerant citations

- The instructions forbid naming a screen, file, command or step that the sources do not name, and ask for a partial answer when the sources cover only part of the question.
- Some models cite as `【1】` or `【1†source】`. Both are accepted and shown as `[1]`, so such an answer is no longer dropped as uncited. Code is never read as citations.
- The answer limit is 900 tokens instead of 500, because some models count hidden reasoning as output.
- The chat shows fenced code and numbered lists.

With 863 chunks the held-out Hit@5 is unchanged at 83.3% (25 of 30), with an MRR@10 of 0.664. The dev Hit@5 went from 88.6% to 90.9%. These figures measure search only. The written answers were not re-measured with a real model.

### Update (2026-12-31): masking docs

The masking fixes in ADR-0013 added a few chunks to the corpus. The held-out Hit@5 went from 83.3% to 80.0% (24 of 30, one question fewer) and the MRR@10 from 0.664 to 0.646. The dev Hit@5 stayed at 90.9%. Search, prompt and threshold are unchanged, and nothing was tuned.

### Update (2026-12-31): partial index and empty replies

- **"Off topic" needs a complete index.** After a restart with changed docs, the index fills for a few minutes. A low best score then said nothing about the question, but Juno still called it off topic. It now judges only after indexing has ended. Stored vectors load first.
- **A provider reply without `choices`** now shows the sources instead of a 500.
- **Numbers.** The docs for these fixes changed the corpus. The held-out Hit@5 stays at 80.0% (24 of 30) with an MRR@10 of 0.645. The dev Hit@5 went from 90.9% to 88.6%, one question fewer. Nothing was tuned.

## Alternatives considered

- **PostgreSQL full-text search plus pgvector.** No inverse document frequency in the ranking, a round trip per query and two more indexes to keep in sync. At this corpus size memory is simpler and ranks better.
- **Embedding the docs in CI and committing the vectors.** No start-up work, but about 1 MB of binary diff on every docs change, and the vectors would be tied to one model build.
- **A larger embedding model or a cross-encoder reranker.** Both rank better, but each needs another 90 MB or more of native memory on a 512 MB instance that already holds MiniLM.
- **Calling the model directly from the backend.** Simpler, but it would skip the gateway's masking, cache, budget and logs: the assistant would not show the product at work.
