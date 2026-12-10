---
name: run-local
description: Start Prahari AI locally end to end (Postgres, backend, dashboard, optional PaySetu chatbot) and confirm each part is healthy. Use when asked to run, start or demo the app locally.
---

# Run Prahari AI locally

Never read or print `.env` / `.env.local`. If they are missing, tell the user to create them from the `.example` files.

1. Prerequisites: Docker running; `backend/models/all-MiniLM-L6-v2/model.onnx` exists (else run `scripts/fetch-embedding-model.sh`).
2. Database: `docker compose -f deploy/docker-compose.yml up -d postgres`.
3. Backend (port 8080). Check first: `curl -s localhost:8080/livez`. If already up, do not start another or kill it without asking. Otherwise run in the background:
   ```bash
   cd backend && set -a && source ../.env && set +a && ./mvnw spring-boot:run
   ```
   Ready when `curl -s localhost:8080/readyz` returns `{"status":"UP"}` and the log shows `local ONNX all-MiniLM-L6-v2`.
4. Dashboard (port 5173): `cd frontend && npm install && npm run dev`.
5. Chatbot (port 5174, optional): needs `examples/paysetu-support/.env.local` with a key created at http://localhost:5173/app/keys. Then `cd examples/paysetu-support && npm install && npm run dev`.
6. Smoke test through the chatbot server (no key handling by you):
   ```bash
   curl -s localhost:5174/api/chat -H 'content-type: application/json' -d '{"messages":[{"role":"user","content":"How do I reset my UPI PIN?"}]}'
   ```
   Send it twice: second response `meta.cache` should be `exact`.

The demo API key is printed only when the database is first created (`PRAHARI_PRINT_DEV_KEY=true`); on an existing database, create a key in the dashboard.

Report the URLs and what is running. To stop: Ctrl+C the dev servers, `docker compose -f deploy/docker-compose.yml down` (add `-v` only if the user wants the data wiped).
