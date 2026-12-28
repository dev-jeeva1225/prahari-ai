# Architecture Decision Records

| ADR | Decision |
|---|---|
| [0001](0001-spring-mvc-with-virtual-threads.md) | Spring MVC on virtual threads instead of WebFlux |
| [0002](0002-thin-provider-adapters.md) | Thin provider adapters instead of a framework on the proxy path |
| [0003](0003-redact-before-cache.md) | Redact personal data before the cache |
| [0004](0004-entity-guarded-semantic-cache.md) | Entity-guarded semantic cache |
| [0005](0005-reserve-then-settle-budgets.md) | Reserve-then-settle budgets with conditional updates |
| [0006](0006-postgres-token-bucket.md) | Rate limiting with a PostgreSQL token bucket |
| [0007](0007-fallback-before-first-byte.md) | Fall back to another provider only before the first byte |
| [0008](0008-local-onnx-embeddings.md) | Local ONNX embeddings by default |
| [0009](0009-hmac-api-keys.md) | HMAC-hashed API keys with prefix lookup and a short principal cache |
| [0010](0010-single-origin-cookie-auth.md) | Single origin via Vercel rewrites, cookie JWT and SPA CSRF |
| [0011](0011-simulated-provider.md) | Simulated provider and request-scoped fault injection |
| [0012](0012-async-batched-request-logging.md) | Asynchronous, batched request logging |
| [0013](0013-pluggable-pii-detectors.md) | Pluggable PII detectors, bank accounts, addresses and deny-lists |
| [0014](0014-ask-prahari-docs-assistant.md) | Ask Prahari, a documentation assistant that runs through the gateway |
| [0015](0015-opt-in-person-name-detection.md) | Opt-in person-name detection with a local NER model |
| [0016](0016-output-guard.md) | Output guard for banned phrases in answers |
| [0017](0017-opt-in-secret-detection.md) | Opt-in secret detection and masking without the server |
