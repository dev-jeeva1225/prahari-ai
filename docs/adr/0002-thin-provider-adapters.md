# ADR-0002: Thin provider adapters instead of a framework on the proxy path

- Status: Accepted
- Date: 2026-12-10

## Context

A gateway must forward requests almost unchanged. Callers rely on fields the gateway does not understand: `tools`, `response_format`, `seed`, vendor extensions. High-level AI frameworks (Spring AI `ChatModel`, LangChain4j) map requests into their own types and back, which can drop or rewrite fields and change streaming chunk shapes.

## Decision

Write a small `LlmProvider` interface and one `OpenAiCompatibleProvider` on the JDK `HttpClient`. The request body stays a Jackson `ObjectNode`; the gateway only rewrites `model` (and sets `stream`/`stream_options`). Gemini (OpenAI-compatible endpoint), Groq, OpenAI, Ollama and similar APIs all use the same adapter. Spring AI was used only off the proxy path, for local ONNX embeddings, and was later removed (see ADR-0008, update of 2026-12-11).

### Update (2026-12, PR #15)

The adapter grew bounded waits and stricter classification: the 60 s non-streaming timeout now covers the body; streams are read on a reader virtual thread into a bounded queue with a 30 s idle timeout and a 5-minute maximum; in-band `{"error":...}` events inside a 200 stream are classified by their code; invalid chunks and bodies are retryable; and upstream error text stays in logs and attempts, never in caller responses.

## Consequences

- Unknown request fields pass through untouched, so any OpenAI SDK works.
- One adapter covers many providers; adding one is configuration.
- About 300 lines of HTTP and SSE parsing to own and test (covered by WireMock tests).
- Providers with a non-OpenAI API (for example Anthropic's native Messages API) need their own adapter or their OpenAI-compatible endpoint.

## Alternatives considered

- **Spring AI ChatModel on the proxy path:** convenient, but lossy for a pass-through proxy, and it couples the gateway's wire format to framework releases.
- **Spring Cloud Gateway:** good for routing, but the pipeline needs to read and change bodies (redaction, caching), which fights its design.
