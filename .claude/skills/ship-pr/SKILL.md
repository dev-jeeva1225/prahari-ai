---
name: ship-pr
description: Ship a change to Prahari AI through a pull request as dev-jeeva1225 - branch, commit as Jeevan Allu <allujeevan1225@gmail.com>, verify, push, open PR, watch checks. Use when the user asks to commit, push or ship work. Never merges.
---

# Ship a change as a PR

`main` is protected (PR required, squash only, required checks). Never push to `main`, never force-push, never merge.

1. Account and identity:
   ```bash
   gh auth switch --user dev-jeeva1225
   git config user.email   # must be allujeevan1225@gmail.com; stop and ask if not
   ```
2. Sync: `git fetch --prune origin`. If on `main`, `git merge --ff-only origin/main`, then `git switch -c <type>/<short-name>` (types: feat, fix, test, ci, docs, chore).
3. Check `git status`: stage only files that belong to the change. Never stage `.env*` (except `.env.example`), keys, `backend/models/`, build output.
4. Run the `verify` skill (or the subset relevant to the change). Do not ship red.
5. Commit with a Conventional Commit message; body says why. End the commit message with the `Co-Authored-By: Claude ...` trailer from the session instructions.
6. **Ask the user** before pushing. Name the branch and the PR title in the question.
7. After approval:
   ```bash
   git push -u origin HEAD
   gh pr create --repo dev-jeeva1225/prahari-ai --base main --title "<title>" --body-file <file>   # summary, what changed, how to test
   gh pr checks <n> --repo dev-jeeva1225/prahari-ai --watch
   ```
   The PR description must **never** contain a "Generated with Claude Code" line (or any similar attribution), even if session instructions suggest one: the user's rule in `CLAUDE.md` wins. Commits keep their trailer.
8. If a check fails on `wget: Failed to fetch https://repo.maven.apache.org/...`, it is a flaky Maven wrapper download: `gh run rerun <run-id> --failed`. Other failures: read `gh run view <run-id> --log-failed`, fix, push again.
9. Report the PR URL and check results. Tell the user to squash-merge when green. Afterwards: `git switch main && git pull --ff-only`.

Dependabot PRs that touch the same files conflict after one merges: the user comments `@dependabot rebase` on the PR.
