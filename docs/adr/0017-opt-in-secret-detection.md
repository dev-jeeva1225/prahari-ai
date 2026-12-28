# ADR-0017: Opt-in secret detection and masking without the server

- Status: Accepted
- Date: 2026-12-28

## Context

Reviewers of a data-leakage challenge raised two points: trying Prahari's masking needed the whole gateway with PostgreSQL, and the evidence for it was hard to find. Their benchmark also runs one process per text, offline, with a 10-second limit.

Running that benchmark showed two gaps. Passwords and API keys pasted into prompts went to the provider unmasked. And the nil UUID was masked as two cards, because a run of zeros passes the Luhn check.

## Decision

**A `SECRET` type, found by rules.** `SecretDetector` accepts two kinds of evidence:

- A shape only a credential has: a JWT, a PEM private key, a known vendor prefix, an `Authorization` header, or a password inside a URL.
- A label next to the value: `DB_PASSWORD=...`, `"apiKey": "..."`, `--password ...`, "my password is ...". The weaker the separator, the more the value must look like a secret, so "my password is wrong" is not masked.

A random-looking string with neither is left alone, because commit hashes and order numbers look the same. References such as `${DB_PASSWORD}` and `os.environ[...]` are not values and are kept.

**Opt-in per policy.** `SECRET` is not in the set a policy starts with. That set, now called `PiiType.STANDARD` (it was `RULE_BASED`), also decides which policies count as full for caching. Adding `SECRET` to it would have made every existing policy partial. No migration changes existing policies.

**Case matters.** Two secrets share a placeholder only when they are identical.

**A secret is never cut by an overlap.** A URL password can end in something that also reads as an email (`pa$$word1@db.example.com`). When a secret partly overlaps another match, both are masked as one secret. A URL password ends at the last `@` before the path, because people paste passwords that were never percent-encoded.

**Values go back into JSON escaped.** A password can hold a quote and a private key holds line breaks. In tool-call arguments values are captured unescaped and restored escaped, so a quote or a line break in a value cannot break the JSON. This applies to tool-call arguments, not to JSON the model writes as message text. This covers every type.

**Allow mode never stores standard types, nor secrets the policy lists.** When the policy lists `SECRET`, the cache check and the log scrub in Allow mode look for secrets too.

**Digits inside a UUID are not a card, an Aadhaar or a phone number,** and a card cannot be one repeated digit. This applies to every policy.

**`MaskCli` runs the same `RedactionSession` as the gateway, with no server.** The `pii` rules now need only the JDK (the deny-list pattern cache was the one use of a library), so `benchmark/mask` compiles them with `javac` in seconds. `benchmark/adapter.py` connects that command to the harness. There is one masking implementation, not a copy for the benchmark.

## Consequences

- Measured in `evals/results/secrets-eval.md`. The first version scored 42 of 42 on the held-out set, yet three code reviews then found about thirty defects, many of them leaks in common forms such as `PGPASSWORD=...` and Markdown. The ones found are fixed and in the tests. So the held-out set is too small to predict recall on real text; expect misses.
- the benchmark run is in `benchmark/results/public-text.md`.
- Not found: a secret with no label and no known shape, a label separated from its value by other words ("password for the database is ...", "password was changed to ..."), a secret split into pieces, base64 of a secret without a label, an unquoted passphrase after its first word, a list of several passwords after the first one, a table column of passwords under a header, a URL password that holds both `@` and `/`, one-time codes, card PINs and CVVs.
- A policy without `SECRET` treats credentials as ordinary text, in the cache and in the request log if it stores content.
- The person-name model is not part of `MaskCli`.

## Alternatives considered

- **On by default.** Safer for new policies, but it changes existing ones without anyone asking.
- **Entropy scoring.** Finds unlabelled keys, but also masks hashes, IDs and encoded data that support answers need.
- **A Python copy of the detector for the harness.** Simpler to run, but it would measure a different program.
