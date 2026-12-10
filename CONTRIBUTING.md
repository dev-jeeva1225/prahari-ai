# Contributing

Thanks for your interest in Prahari AI.

## Development setup

Follow the Quickstart in [README.md](README.md). You need Java 21, Node 20+ and Docker.

## Before opening a pull request

1. Backend: `cd backend && ./mvnw verify` (unit, integration and architecture tests; Docker must be running for Testcontainers).
2. Frontend: `cd frontend && npm run lint && npm run build && npx vitest run`.
3. Add or update tests for behaviour you change. Core packages (`gateway`, `pii`, `cache`, `budget`, `ratelimit`, `provider`) should keep their coverage.
4. If you change a design decision, add or update an ADR in [docs/adr](docs/adr).

## Conventions

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `refactor:`, `chore:`).
- Keep pull requests small and focused.
- Schema changes go in a new Flyway migration (`V<n>__description.sql`); never edit an applied migration.
- Never commit secrets. Use `.env` (git-ignored) and document new variables in `.env.example` and the README.
- Never log prompt text or personal data.

## Reporting bugs

Open an issue with steps to reproduce, expected and actual behaviour, and the `x-prahari-request-id` of an affected request if you have one. For security issues, see [SECURITY.md](SECURITY.md).
