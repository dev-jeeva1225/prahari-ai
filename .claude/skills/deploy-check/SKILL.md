---
name: deploy-check
description: Smoke-test the deployed Prahari AI (Render backend, Vercel dashboard, Vercel PaySetu chatbot) - health, demo scenarios, headers, chatbot round trip. Use after a deploy or before an interview demo.
---

# Check the live deployment

Ask the user for the URLs if they are not in `README.md`. No credentials are needed: use only public endpoints.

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
6. Report a table: check, result, latency. For failures, say which layer (Render, rewrite, chatbot env vars) is most likely at fault.
