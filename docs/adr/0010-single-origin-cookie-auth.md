# ADR-0010: Single origin via Vercel rewrites, cookie JWT and SPA CSRF

- Status: Accepted
- Date: 2026-12-10

## Context

The frontend is on Vercel and the backend on Render. Calling the backend directly from the browser means CORS, and storing a token in `localStorage` exposes it to any XSS.

## Decision

Vercel rewrites `/api/*` and `/v1/*` to the backend, so the browser sees one origin (the Vite dev server proxy does the same locally). The dashboard session is a JWT (HS256, 8 h) in an `httpOnly`, `SameSite=Strict` cookie, `Secure` in production. State-changing admin requests need a CSRF token in Spring Security's SPA mode (`XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). `/v1/**` (API keys, no cookies), login and the public demo endpoints are exempt.

## Consequences

- No CORS configuration; JavaScript cannot read the session token.
- CSRF protection is defence in depth on top of `SameSite=Strict`.
- Stateless sessions: logout clears the cookie, but a stolen token stays valid until it expires. Acceptable with an 8-hour TTL.
- Long SSE streams through Vercel's rewrite must be verified on deploy; if they are buffered or cut, the browser can open SSE directly to the backend with a strict CORS allowlist.

## Alternatives considered

- **Bearer token in localStorage:** simple, but readable by XSS.
- **Server sessions:** easy revocation, but needs shared session storage across instances.
