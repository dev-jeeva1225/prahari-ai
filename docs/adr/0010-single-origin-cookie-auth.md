# ADR-0010: Single origin via Vercel rewrites, cookie JWT and SPA CSRF

- Status: Accepted
- Date: 2026-12-10

## Context

The frontend is on Vercel and the backend on Render. Calling the backend directly from the browser means CORS, and storing a token in `localStorage` exposes it to any XSS.

## Decision

Vercel rewrites `/api/*` and `/v1/*` to the backend, so the browser sees one origin (the Vite dev server proxy does the same locally). The dashboard session is a JWT (HS256, 8 h) in an `httpOnly`, `SameSite=Strict` cookie, `Secure` in production. State-changing admin requests, including login and demo sign-in (since PR #15), need a CSRF token in Spring Security's SPA mode (`XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`). `/v1/**` (API keys, no cookies) and the public `/api/v1/demo/**` endpoints are exempt.

### Update (2026-12, PR #15)

- **CSRF on login and demo sign-in.** Without it, another site could sign a visitor into an attacker's account (login CSRF). Both now require the token; the SPA fetches `/api/v1/auth/csrf` first.
- **Revocable sessions.** The JWT carries a token version (`tv`); `SessionCookieFilter` compares it with `users.token_version` and reads the current role and tenant from the database (cached 10 s). Logout and password changes bump the version. Tokens without a version are rejected.
- **Login limits.** Besides 10 attempts per minute per IP, failed attempts are limited to 5 per minute per account, across IPs. The client IP comes from the trusted hop of `X-Forwarded-For` (`ClientIpResolver`), not from the spoofable leftmost entry.

## Consequences

- No CORS configuration; JavaScript cannot read the session token.
- CSRF protection is defence in depth on top of `SameSite=Strict`.
- Mostly stateless sessions: the JWT is verified without a session store, but each request also checks a per-user token version (since PR #15), so logout and password changes revoke every copy of the cookie.
- Long SSE streams through Vercel's rewrite must be verified on deploy; if they are buffered or cut, the browser can open SSE directly to the backend with a strict CORS allowlist.

### Update (2026-12-27): the demo switch covers the demo viewer

`PRAHARI_DEMO_ENABLED=false` used to turn off the demo endpoints but not the demo sign-in, so anyone who could reach a private installation could read its dashboard. It now also closes the sign-in and rejects demo sessions issued earlier. The model list and the Playground stay for signed-in users.

## Alternatives considered

- **Bearer token in localStorage:** simple, but readable by XSS.
- **Server sessions:** easy revocation, but needs shared session storage across instances.
