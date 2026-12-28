# Contributing

Thanks for your interest in Prahari AI.

## Development setup

Follow the Quickstart in [README.md](README.md). You need Java 21, Node 22 or newer (Vite 8 needs ^20.19 or >=22.12; CI uses 22) and Docker. [docs/LOCAL_TESTING.md](docs/LOCAL_TESTING.md) walks through running and testing every feature.

## Before opening a pull request

1. Backend: `cd backend && ./mvnw verify` (unit, integration and architecture tests; Docker must be running for Testcontainers).
2. Frontend: `cd frontend && npx tsc -p tsconfig.app.json --noEmit && npm run lint && npx vitest run && npm run build` (zero lint warnings).
3. Example chatbot: `cd examples/paysetu-support && npx vitest run && npm run build`.
4. Add or update tests for behaviour you change. Core packages (`gateway`, `gateway.web`, `pii`, `cache`, `budget`, `ratelimit`, `provider`) should keep their coverage.
5. If you change a design decision, add or update an ADR in [docs/adr](docs/adr). If behaviour changes, update [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [learnings/](learnings/README.md) in the same pull request.
6. After editing any documentation, run `python3 scripts/build-docs-bundle.py` and commit the result; CI fails on a stale bundle. After editing the user guide (`frontend/src/content/user-guide.md`), first run `scripts/build-user-guide-pdf.sh` and commit the PDF too.

## Conventions

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `refactor:`, `chore:`).
- Keep pull requests small and focused.
- Schema changes go in a new Flyway migration (`V<n>__description.sql`); never edit an applied migration.
- Never commit secrets. Use `.env` (git-ignored) and document new variables in `.env.example` and the README.
- Never log prompt text or personal data.

## Reporting bugs

Open an issue with steps to reproduce, expected and actual behaviour, and the `x-prahari-request-id` of an affected request if you have one. For security issues, see [SECURITY.md](SECURITY.md).
