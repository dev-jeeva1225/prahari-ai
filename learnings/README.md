# Learnings: Prahari AI from zero to the code

A guided course through this repository. Read the four files in order and you will understand
what Prahari does, the concepts it rests on, how it is designed, and how every part is built.
Every statement was checked against the code on `main` as deployed in Dec 2026 (through PR #29);
when the code and an older doc disagree, trust the code. The system runs live: dashboard
`https://prahari-ai-sigma.vercel.app`, PaySetu chatbot `https://paysetu-support.vercel.app`,
backend `https://prahari-ai-csfx.onrender.com` (Render free, Neon).

## Reading order

| # | File | What you get | Reading time* |
|---|---|---|---|
| 1 | [01-functional-overview.md](01-functional-overview.md) | The problem, the users, 14 step-by-step scenarios with sample requests, responses and headers, what Prahari does not do, glossary | 25–30 min |
| 2 | [02-prerequisites.md](02-prerequisites.md) | **Part A:** every concept from HTTP to load testing, each linked to the file that uses it. **Part B:** one section per tool in the stack (54 tools, from Git to Gemini), each explained from zero to exactly how far Prahari uses it, with commands, pitfalls and self-check questions. Ends with a learning path. | Part A 35–45 min; Part B 90–110 min in full, or 3–5 min per tool as reference |
| 3 | [03-high-level-design.md](03-high-level-design.md) | Goals, requirements, context and component diagrams, the pipeline, six sequence diagrams, data model, deployment, decisions, scaling, security, failure modes, measured results | 35–40 min |
| 4 | [04-low-level-design.md](04-low-level-design.md) | Package-by-package walkthrough, class diagrams, algorithms in pseudo-code, schema per table, API reference, configuration, frontend, PaySetu, tests and CI, a guided trace through the code | 75–90 min, plus time in the code |

\* At about 150–200 words per minute for technical text. Budget extra time for the diagrams and
for opening the referenced files.

## Who should read what

| You are | Read |
|---|---|
| New to backend development (student, fresher) | All four, in order. In file 02, read Part A fully, then the Part B sections named in the learning path as you reach each step. Do the self-check questions before file 03. |
| A developer who wants to call Prahari from an app | File 01 (sections 4 and 5) and the API reference in file 04 §6 |
| Preparing to explain the design in an interview | Files 01 and 03, then file 04 §4 (algorithms) and §11 (trace exercise) |
| About to change backend code | Files 03 and 04 in full, the Java backend sections of file 02 Part B (B13 to B32), then the test classes listed in file 04 §10 |
| Working on the dashboard | File 01 scenarios L and M, file 02 Part B B41 to B51, file 03 §6.6, file 04 §6.2 and §8 |
| Operating a deployment | File 02 Part B B7 to B12 and B16, file 03 §8, §11, §12, file 04 §7 |
| Setting up your machine for the first time | File 02 Part B B1, B7, B8, B13, B14, B41, then `docs/LOCAL_TESTING.md` |

## How these files relate to `docs/`

`docs/` holds the project's own plan, architecture notes and decision records (ADRs). These
learning files explain the same system for a reader who is new to it and link to the ADRs for
the "why". The ADRs keep their original decision text; ADRs whose facts PR #15 changed
(0001–0005, 0008–0010, 0012) carry a dated "Update (2026-12, PR #15)" note; 0006, 0007 and 0011
were still accurate and are unchanged. ADR-0008 has a second note (2026-12-11): the embedder now
calls ONNX Runtime directly, without Spring AI (PR #25). `docs/PLAN.md` is the original plan, with a
"Status vs plan" note at the top. `docs/LOCAL_TESTING.md` is the hands-on runbook and
`docs/DEPLOYMENT.md` the step-by-step deployment guide. If any doc and the code disagree, trust the code.

## Conventions

- Paths are relative to the repository root. `…/prahari/` means
  `backend/src/main/java/ai/prahari/`.
- Code is referred to by class and method name, not line number, so references survive edits.
- Measured numbers come only from `README.md` "Measured results", `evals/results/` and
  `loadtest/results/`. Example header values marked *illustrative* are not measurements.
- All personal data in examples is synthetic test data from the repository.
