---
name: verify
description: Run every Prahari AI check (backend tests and coverage, frontend types/lint/tests/build, example chatbot tests/build, secret scan) and report pass/fail with counts. Use before opening a PR or when asked whether the project is green.
---

# Verify Prahari AI

Run the CI checks locally, except the Docker image build. Docker must be running (backend tests use Testcontainers).

1. Backend:
   ```bash
   cd backend && ./mvnw -B verify > /tmp/prahari-verify.log 2>&1; tail -3 /tmp/prahari-verify.log
   grep -h "Tests run" target/surefire-reports/*.txt | awk -F'[ ,]+' '{t+=$3; f+=$5; e+=$7; s+=$9} END {print "tests",t,"failures",f,"errors",e,"skipped",s}'
   ```
   Coverage: `backend/target/site/jacoco/jacoco.csv` (report line coverage overall and for pii, cache, ratelimit, budget, provider, gateway).
   If the dev server holds port 8080 it does not matter: tests use random ports.
2. Frontend:
   ```bash
   cd frontend && npx tsc -p tsconfig.app.json --noEmit && npm run -s lint && npx vitest run && npm run -s build
   ```
   Lint must report zero warnings.
3. Example chatbot:
   ```bash
   cd examples/paysetu-support && npx vitest run && npm run -s build
   ```
4. Secret scan over full history:
   ```bash
   docker run --rm -v "$PWD:/repo" ghcr.io/gitleaks/gitleaks:v8.24.3 git /repo --config /repo/.gitleaks.toml --redact --no-banner --exit-code 1
   ```
5. Workflows (only if `.github/` changed): `docker run --rm -v "$PWD":/repo -w /repo rhysd/actionlint:latest -no-color`
6. Docs bundle: `python3 scripts/build-docs-bundle.py --check`. If it is stale, run the script without `--check` and commit the output.

Report one table: check, result, counts. On failure, quote the shortest decisive error line and the file:line, then fix only if asked.
