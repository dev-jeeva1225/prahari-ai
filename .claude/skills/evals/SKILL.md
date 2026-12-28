---
name: evals
description: Re-run the Prahari AI cache-safety and PII evals (and optionally the k6 load test), then update the README "Measured results" table from the generated reports. Use after changing PiiDetector, EntityFingerprint, thresholds or embeddings.
---

# Re-measure Prahari AI

1. Evals (real ONNX models: needs `backend/models/all-MiniLM-L6-v2` and `backend/models/distilbert-NER`; see `scripts/fetch-*-model.sh`):
   ```bash
   cd backend && PRAHARI_EVALS=true ./mvnw -q -B test -Dtest='*EvalTest' -Dsurefire.failIfNoSpecifiedTests=false
   ```
   Outputs in `evals/results/`: `cache-eval.md`, `pii-eval.md`, `names-eval.md`, `ask-eval.md`.
2. Read the reports. Key numbers:
   - cache: false-hit rate without vs with guard at the recommended threshold, paraphrase recall, held-out false-hit rate;
   - PII: precision / recall per type, negatives with no false detection.
3. Integrity rules:
   - `evals/cache/holdout.jsonl` is never used to tune word lists or thresholds. If held-out results get worse, report it; do not edit the held-out set. The same rule covers `evals/pii/holdout.jsonl`, `evals/pii/names/holdout.jsonl` and `evals/ask/holdout.jsonl`.
   - Recommended threshold must stay >= 0.90 (lower ones over-fit; see the report).
   - If the recommended threshold changes, update the default only after asking. It lives in two places: `TenantBootstrap` (new demo policies) and the `similarity_threshold` column default in `V1__baseline.sql`. Changing the DB default needs a new Flyway migration (never edit V1); existing policies keep their stored value unless the migration updates them.
4. Load test (optional, needs the backend on :8080 and a key the user created on a policy with high rpm/tpm): usage is in the header of `loadtest/gateway.js` and method in `loadtest/results/local-2026-12-10.md`; write `loadtest/results/local-<date>.md`, labelled as laptop measurements.
5. Update `README.md` "Measured results" rows with the new numbers and the date. Never write numbers that are not in a report file.
