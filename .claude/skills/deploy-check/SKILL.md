---
name: deploy-check
description: Smoke-test the deployed Prahari AI (Render backend, Vercel dashboard, Vercel PaySetu chatbot) - health, demo scenarios, headers, chatbot round trip. Use after a deploy or before an interview demo.
---

# Check the live deployment

Ask the user for the URLs if they are not in `README.md`. No credentials are needed: use only public endpoints. Deployment steps themselves are in `docs/DEPLOYMENT.md`.

1. Wake the backend (Render free tier sleeps after 15 minutes; first call can take ~50 s):
   ```bash
   curl -s --max-time 90 https://<backend>/livez; curl -s https://<backend>/readyz
   ```
   Expect `{"status":"UP"}` from readyz (includes the database).
2. Through the dashboard origin (proves the Vercel rewrites work):
   ```bash
   curl -s https://<dashboard>/api/v1/demo/models
   curl -s -X POST https://<dashboard>/api/v1/demo/scenarios/cache/run
   curl -s -X POST https://<dashboard>/api/v1/demo/scenarios/outage/run
   ```
   Expect cache steps miss → exact → semantic → miss → guard_blocked, and the outage circuit opening.
3. Security headers on the dashboard: `curl -sI https://<dashboard>/` shows `content-security-policy`, `strict-transport-security`, `x-content-type-options`.
4. Metrics must NOT be public: `curl -s -o /dev/null -w '%{http_code}' https://<backend>/actuator/prometheus` should not be 200.
5. Chatbot: `curl -s https://<chatbot>/api/chat -H 'content-type: application/json' -d '{"messages":[{"role":"user","content":"How do I reset my UPI PIN?"}]}'` twice; second `meta.cache` is `exact`.
6. Dashboard login through the Vercel origin (proves cookies + CSRF work across the rewrite), as the public demo viewer:
   ```bash
   J=$(mktemp); curl -s -c $J -b $J https://<dashboard>/api/v1/auth/csrf >/dev/null
   T=$(awk '$6=="XSRF-TOKEN"{print $7}' $J)
   curl -s -c $J -b $J -X POST https://<dashboard>/api/v1/auth/demo -H "X-XSRF-TOKEN: $T" -o /dev/null -w '%{http_code}\n'   # 200
   curl -s -b $J https://<dashboard>/api/v1/auth/me                                                                        # role VIEWER
   ```
7. Live feed (SSE) through the rewrite: with the same cookie jar, `curl -sN --max-time 40 -b $J https://<dashboard>/api/v1/events/stream` must print `event:ready` at once and a `:` heartbeat comment within about 25 s. Run a demo scenario meanwhile and an `event:request` line should appear. Buffering or a timeout means the rewrite does not stream.
8. Swagger exposure: `curl -s -o /dev/null -w '%{http_code}' https://<backend>/api/v1/openapi` is 200 when `SPRINGDOC_ENABLED` is on (the default; Swagger UI is at `/api/v1/docs`) and 404 when it is off. Report which one, matching the choice recorded in `docs/DEPLOYMENT.md`.
9. Trusted-proxy hops (`PRAHARI_TRUSTED_PROXY_HOPS`): run the cache scenario 7 times within a minute from this machine through the dashboard origin; the 7th returns 429 (6 per minute per IP). Then, within the same minute, ask the user to run it once from a different network (phone hotspot): it must succeed. If the second network also gets 429, every visitor shares one bucket, so the hop count points at a proxy. If the first network is never limited, it points at a proxy pool. In both cases tell the user to open `https://<dashboard>/api/v1/network-check` signed in as the admin, set the hops from the `X-Forwarded-For` chain as `docs/DEPLOYMENT.md` describes (live value: `4`), and re-check.
10. Report a table: check, result, latency. For failures, say which layer (Render, rewrite, chatbot env vars) is most likely at fault.
