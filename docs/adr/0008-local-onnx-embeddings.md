# ADR-0008: Local ONNX embeddings by default

- Status: Accepted
- Date: 2026-12-10

## Context

The semantic cache needs an embedding for every cacheable miss and lookup. Hosted embedding APIs have free-tier quotas, add a network round trip, and would send prompt text to another third party. The public demo can be hit by many visitors.

## Decision

Run all-MiniLM-L6-v2 (384 dimensions) in-process on ONNX Runtime through Spring AI Transformers (`LocalOnnxEmbeddingProvider`). The model files are fetched once by `scripts/fetch-embedding-model.sh` with a checksum check, and baked into the Docker image. The model is warmed up at start. If loading fails, the gateway falls back to `HashingEmbeddingProvider` (lexical feature hashing) and logs a warning. Tests use the hashing provider.

### Update (2026-12, PR #15)

- **Platform threads for inference.** Native ONNX calls pin virtual threads, so inference now runs on 1–2 platform threads with a bounded queue (256, fail fast when full) and a 10 s timeout. A failed or rejected embedding skips the cache instead of failing the request.
- **No silent truncation.** MiniLM reads at most 128 tokens. An untruncated tokenizer now detects longer prompts, which are cached exact-only, because a match on the first 128 tokens could ignore a different tail.
- **Vectors tagged by model.** `cache_entries.embedding_model` (migration V5) records `local-minilm` or `hashing`, and lookups filter on it, so a fallback to hashing never compares incompatible vectors. Zero-norm vectors are not stored.
- **Memory.** The Dockerfile now uses G1 with periodic collection and keeps the heap at 60% of the container, because the model is read into the heap as one ~90 MB array at start-up; the comments there record the measurements.

## Consequences

- No quota, no network call, no extra data sharing; a few milliseconds per embedding on CPU.
- About 90 MB of model plus ONNX Runtime memory, which must fit in a 512 MB free instance next to the JVM. This is the main deployment risk; JVM heap limits must leave room for it.
- MiniLM is small; a larger model would separate paraphrases better. The `EmbeddingProvider` interface allows swapping, but the column dimension (384) is fixed by migration.
- The first inference is slow without warm-up (about 14 s observed), hence the warm-up call.

## Alternatives considered

- **Gemini embeddings API:** better quality, but quota-limited and remote.
- **Separate embedding service:** cleaner scaling, but another free-tier service to keep awake.
