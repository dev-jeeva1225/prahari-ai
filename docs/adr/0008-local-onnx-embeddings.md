# ADR-0008: Local ONNX embeddings by default

- Status: Accepted
- Date: 2026-12-10

## Context

The semantic cache needs an embedding for every cacheable miss and lookup. Hosted embedding APIs have free-tier quotas, add a network round trip, and would send prompt text to another third party. The public demo can be hit by many visitors.

## Decision

Run all-MiniLM-L6-v2 (384 dimensions) in-process on ONNX Runtime through Spring AI Transformers (`LocalOnnxEmbeddingProvider`). The model files are fetched once by `scripts/fetch-embedding-model.sh` with a checksum check, and baked into the Docker image. The model is warmed up at start. If loading fails, the gateway falls back to `HashingEmbeddingProvider` (lexical feature hashing) and logs a warning. Tests use the hashing provider.

## Consequences

- No quota, no network call, no extra data sharing; a few milliseconds per embedding on CPU.
- About 90 MB of model plus ONNX Runtime memory, which must fit in a 512 MB free instance next to the JVM. This is the main deployment risk; JVM heap limits must leave room for it.
- MiniLM is small; a larger model would separate paraphrases better. The `EmbeddingProvider` interface allows swapping, but the column dimension (384) is fixed by migration.
- The first inference is slow without warm-up (about 14 s observed), hence the warm-up call.

## Alternatives considered

- **Gemini embeddings API:** better quality, but quota-limited and remote.
- **Separate embedding service:** cleaner scaling, but another free-tier service to keep awake.
