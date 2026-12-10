# Security Policy

## Reporting a vulnerability

Please do not open a public issue for security problems. Report them privately through GitHub's "Report a vulnerability" (Security Advisories) on this repository. Include steps to reproduce and the impact you expect.

You can expect an acknowledgement within a few days. This is a personal open-source project, so there is no bug bounty.

## Scope

In scope: authentication and API-key handling, tenant isolation, PII redaction bypasses that cause raw personal data to reach a provider, cache or log, budget or rate-limit bypasses, and injection issues.

Out of scope: the public demo's simulated providers returning canned text, rate limits on the free-tier demo deployment, and denial of service against free-tier hosting.

## How the project protects data

- API keys are stored only as HMAC-SHA-256 hashes with a server-side pepper.
- Dashboard sessions use httpOnly, SameSite=Strict cookies with CSRF protection on writes.
- Personal data is redacted before caching and logging; prompt text is stored only when a policy enables it.
- Secrets come only from environment variables.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#10-security-model) for details.
