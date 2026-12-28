# ADR-0015: Opt-in person-name detection with a local NER model

- Status: Accepted
- Date: 2026-12-15

## Context

ADR-0013 left names as the one common kind of personal data that Prahari did not mask. Names have no fixed shape and no checksum, so rules cannot find them: "Ravi" is a name, "Gandhi Nagar" is a place, "Tata" is a brand and "Diwali" is a festival. Finding them needs a statistical model.

Three constraints shaped the choice:

- **Memory.** The backend runs on Render's free plan: 512 MB for the whole process, 0.1 CPU. Without a name model it peaked at 366 MB on a fresh database (the worst case, while it embeds every documentation chunk).
- **Indian names.** Customers write regional names ("Lalremruati Pachuau"), initials ("S. P. Balasubramaniam"), honorifics ("Shri", "Smt."), all-lowercase chat and Hinglish ("Mera naam Rahul hai").
- **No network call per request.** Masking happens before anything leaves the gateway, so the detector must run in-process.

## Decision

**Measure before choosing.** Two eval sets were written before any model was tried and committed on their own: `evals/pii/names/dev.jsonl` (60 cases, 45 names) and `evals/pii/names/holdout.jsonl` (40 cases, 31 names). Both include hard negatives: places named after people, brands, festivals, acronyms and job titles. Four int8 ONNX models were compared in a throwaway Python harness. The clean-up rules below were tuned on the dev set only; the held-out set was then run once.

| Model | Size | Held-out precision | Held-out recall | Notes |
|---|---:|---:|---:|---|
| bert-base-NER | 109 MB | 93.9% | 31 / 31 | Peak 512 MB in the container: no headroom |
| **distilbert-NER** | 66 MB | **96.6%** | **28 / 31** | Peak 466 MB in the container (479 MB with the final code) |
| GLiNER PII edge | 46 MB | 78% | 28 / 31 | Zero-shot; 8 false detections |
| GLiNER small v2.1 | 183 MB | not run | not run | About 680 MB in Python alone |

Each candidate ran in the real image in a 512 MB / 0.1 CPU container on a fresh database, next to an image with no name model. bert-base-NER reached exactly 512 MB at peak, so the next spike would kill the process. distilbert-NER peaked at 466 MB (about 440 MB steady) and one bare model call took 100 to 200 ms.

The final code was measured the same way, with names on: peak 479 MB, about 450 MB steady, no OOM; the model was ready 37 s after startup. Over 12 short messages with two names each, the PII stage took 402 ms at the median (mean 442 ms, max 908 ms), against 0.4 ms for the same messages under a policy without `PERSON`. That is more than the bare model call: it includes tokenization and two names per message, on a JVM that shares its 0.1 CPU with everything else.

**distilbert-NER, int8, from a pinned revision.** `onnx-community/distilbert-NER-ONNX` (Apache-2.0, converted from `dslim/distilbert-NER`, trained on CoNLL-2003). `scripts/fetch-name-model.sh` and the Dockerfile download `model_int8.onnx`, `tokenizer.json` and `config.json` from a fixed commit and verify the SHA-256 of all three. Only the person labels (`B-PER`, `I-PER`) are used, and they are read from `config.json`, not hard-coded.

**Off by default, turned on per server, chosen per policy.** `PRAHARI_PII_NAMES_ENABLED=true` makes the server load the model; a policy then masks names when its types include `PERSON`. The model costs about 110 MB, and about 0.4 s per short message on the free plan, so a server that does not need names should not pay for it. `PERSON` is not in `PiiType.RULE_BASED`, and that set, not "all types", decides what counts as a full policy (for caching) and what stored text is scrubbed of. No migration adds `PERSON` to existing policies, unlike V6 in ADR-0013: turning it on silently would make every request slower.

**Loaded in the background after startup.** Loading takes about 40 seconds at 0.1 CPU (37 s measured). Doing it on the first request that needs names would time that request out, and doing it before startup finishes would delay the health check. `NameDetectionConfig` starts a platform thread on `ApplicationReadyEvent`; `LoadingNameFinder` reports `LOADING`, then `READY` after one warm-up call, or `FAILED`.

**Fail closed.** If a policy asks for names and the model is not ready, busy, timed out or failed, the request is rejected with 503 `pii_detector_unavailable` and `Retry-After: 15`, and nothing is sent upstream. Returning "no names found" instead would send names to the provider against the policy. The dashboard API refuses to save `PERSON` while detection is off or failed, and `GET /api/v1/pii/status` tells the dashboard which state the server is in.

**Same pipeline as every other type, settled last.** `NameDetector` is one more `Detector`: placeholders (`[PERSON_1]`), restore and streaming restore are shared. Names are resolved after every rule-based match: a rule match always wins an overlap, so a name never removes an email or a phone number. Model spans are fuzzy and often only partly overlap a rule match ("Ravi Kumar" against the deny-listed "Kumar Industries"), so the part of the name outside every rule match is still masked ("Ravi"), instead of being dropped with the overlap. The same name written with different case or spacing shares one placeholder.

**Inference details.**

- The text is cut at whitespace into pieces of at most 1,000 characters. A piece with more than 512 tokens is split again, so a long prompt is scanned in full, never truncated.
- Each word takes the label of its first sub-token. Name words separated only by spaces, tabs or dots are joined ("S. P. Balasubramaniam"); a line break separates two people.
- The tokenizer reports offsets in code points; they are converted to UTF-16 positions, so an emoji before a name cannot shift the mask.
- All-lowercase text is capitalised word by word for the model only (a cased model sees nothing in "deepak sharma"); positions are unchanged.
- Clean-up, tuned on the dev set: honorifics and greetings before a name and Hinglish particles after it are trimmed, as are punctuation, a possessive "'s" and a full stop that does not end an initial. Spans with fewer than two letters and a few words the model mistakes for names ("mera", "sir") are dropped.
- One `find` call has a 20 s deadline across all its pieces, so a very long prompt fails closed (503) instead of holding the request for minutes.
- Inference runs on one platform thread through `NativeCallPool`, which the embedding model now uses too (ADR-0008): a virtual thread in a native call would pin its carrier. The session loads from the file path with no CPU arena.
- Chat clients resend the whole conversation each turn, so results are cached by the SHA-256 of the text (4,096 entries, 30 minutes). The cache holds digests and positions only, never text or names. The model runs outside the cache's lock: a virtual thread waiting inside a lock would pin its carrier thread.
- A loading error of any kind, including a native library that will not link, ends in `FAILED`, never an endless `LOADING`.

**Honest numbers.** `NameEvalTest` runs both sets through `PiiDetector`, as the gateway does, and writes `evals/results/names-eval.md`. The Java results match the Python harness exactly.

## Consequences

- Held-out: 28 of 31 names found, one false detection, F1 0.933. Missed: "S. P. Balasubramaniam" (initials), "Lalremruati Pachuau" (a Mizo name) and "deepak yadav" (all lowercase, with no capitalised context). Masked by mistake: "account" in a Hinglish sentence.
- Dev: precision 95.1%, recall 86.7%. Known weak spots are single lowercase names ("this is ajay"), names inside Hinglish ("Aap Vinod ji ko") and festivals named after gods ("Ganesh Chaturthi").
- Both sets are small and written by the same author as the rules, so they are a sanity check, not a benchmark.
- With names on, the free plan has about 33 MB of headroom at peak. The demo deployment leaves it off.
- The 0.4 s figure is for one short message. Time grows with the text: roughly one model call per 1,000 characters, and each new message in a conversation is scanned once.
- After a restart, requests from policies with `PERSON` get 503 for about 40 seconds while the model loads.
- Stored request logs from partial or ALLOW policies are scrubbed of rule-based types only, not of names: running the model on every stored text would double its cost. Policies with `PERSON` store names already masked.
- The image is about 66 MB larger, because the model is always included.
- Rolling back to a build without `PERSON` needs `PERSON` removed from every policy first: older builds cannot read the stored type.

## Alternatives considered

- **bert-base-NER.** The best recall (31 of 31) but no memory headroom on the free plan. A host with 1 GB could use it by changing the fetch script, the model directory and the checksums.
- **GLiNER (zero-shot).** Can be asked for "person" directly and the PII edge model is the smallest, but its precision on the dev set was much lower, and the small v2.1 model does not fit in memory.
- **Load the model on first use.** Saves memory until a policy needs names, but the first such request would wait about 40 seconds at 0.1 CPU and time out.
- **Let names through when the model is unavailable.** Keeps requests flowing, but breaks the policy's promise silently. A 503 with `Retry-After` is visible and short.
- **A list of common Indian names.** Cheap, but it cannot tell "Lakshmi" in "Lakshmi Road" from a person, misses every name not on the list, and would be large.
- **A hosted NER API.** Adds a network hop and sends the very text the gateway is meant to protect to another third party.

## Update (2026-12-28)

`PiiType.RULE_BASED` is now called `PiiType.STANDARD` and also leaves out the opt-in `SECRET` type (ADR-0017).
