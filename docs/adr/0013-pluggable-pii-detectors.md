# ADR-0013: Pluggable PII detectors, bank accounts, addresses and deny-lists

- Status: Accepted
- Date: 2026-12-14

## Context

Prahari masked seven types: Aadhaar, PAN, card, UPI, IFSC, phone and email. All of them have a fixed shape, so one regular expression plus a checksum per type was enough, and the rules lived in one hard-coded list in `PiiDetector`.

Three common kinds of personal data were not covered:

- **Bank account numbers.** Customers paste them for refunds. They are only 9 to 18 digits, with no checksum, so any long number would look like one.
- **Postal addresses.** Customers paste them for deliveries and KYC. An address has no fixed shape at all.
- **Business-specific terms.** A client name or an internal project name can be sensitive for one tenant and harmless for another.

Names are the remaining gap. They need a statistical model and are a separate decision.

## Decision

**A `Detector` interface and a registry.** Each type is one or more `Detector` implementations listed in `PiiDetector.BUILT_IN`. `RegexDetector` covers the old rules unchanged. Overlap resolution, folding, redaction, restore and the placeholder pattern are shared, and the placeholder pattern is now built from `PiiType`, so a new type needs no change there. Type names stay at most seven letters, which keeps the streaming hold-back bound (16 characters) unchanged; a unit test enforces it.

**`ACCOUNT`: a label is required.** A 9–18 digit run is masked only right after a label: `a/c`, `acct`, `acc`, `account` or `khata`, optionally followed by `no`, `number` or `#`, and `is`, `:` or `-`. A run of one repeated digit is rejected. `ACCOUNT` comes second in `PiiType` order, so a labelled account number wins over the same digits read as an Aadhaar or a card.

**`ADDRESS`: anchored on the PIN code.** `AddressDetector` finds each 6-digit PIN code and walks back over short comma- or line-separated segments until a clause boundary. The address starts at the earliest segment with an address word ("road", "nagar", "sector", ...) or a numbered unit ("Flat 302", "H.No 8-2-293"), plus a short house number in the segment before ("14, 2nd Cross"). Two rules keep prose out: function words ("to", "grew", "code") may not appear between the address start and the PIN code, and a unit word needs a digit right after it ("Flat rate" is not an address).

**`CUSTOM`: a per-policy deny-list.** Policies get `pii_custom_terms` (Flyway V6). Terms are matched as whole words, ignoring case, longest first, on folded text, and are quoted so they are never read as regular expressions. Compiled patterns are cached per term list. The admin API accepts up to 100 terms of 2 to 64 characters.

**Migration.** V6 adds the three types to every policy that masked all seven before. Without this, such a policy would become a partial policy, and the gateway skips the cache for partial policies when PII remains. V6 also deletes all cache entries: they were redacted without the new types and may hold raw account numbers or addresses.

**Honest measurement.** A hand-written held-out set (`evals/pii/holdout.jsonl`, 40 cases) was written before the two new detectors and is never used to tune them. `PiiEvalTest` reports it separately from the template-generated dev set.

## Consequences

- Policies that masked everything now also mask bank accounts and addresses. More text is masked for existing tenants; that is the intended behaviour.
- Held-out results at the time of writing: accounts 13 of 13, addresses 15 of 16, no false detections on 12 hard negatives. The one miss uses a regional road word ("Salai") that is not in the list.
- Addresses without a PIN code, and addresses with no listed address word, are not masked. Account numbers without a label are not masked.
- Masking a whole address hides its city too, so the model cannot use the city in its answer. A caller who needs that can list fewer types in the policy.
- The held-out set is small and written by the same author as the detectors, so it is a sanity check, not a benchmark.

### Update (2026-12-15): names

Names are now a `PERSON` type, found by a local NER model through one more `Detector` (`NameDetector`), as this ADR expected. The model is opt-in per server and per policy, so `PiiType.RULE_BASED` (every type except `PERSON`) replaced "all types" wherever the gateway decides whether a policy is full, and no migration adds `PERSON` to existing policies. See ADR-0015.

### Update (2026-12-28): secrets

`PiiType.RULE_BASED` is now `PiiType.STANDARD`: every type except the opt-in `SECRET` (ADR-0017) and `PERSON`. The deny-list pattern cache uses a JDK map instead of Caffeine.

### Update (2026-12-31): values next to other numbers

A code review found common formats that stayed unmasked. The rules treated any digit after a space as part of the same number, so "card 4111 1111 1111 1111 12/29" failed the Luhn check and an Aadhaar followed by a phone number was skipped. Now:

- `CardDetector` finds a card written in a usual grouping next to another number.
- Aadhaar, account and PIN code rules accept a following date or phone number, and grouped IDs in a row are read one by one. A short group that continues the same number still rejects them.
- Account labels may have a dot ("Acc. No."), be a JSON key (`account_number`, `accountNumber`) and have quotes. `account_id` is not a label.
- A labelled PIN code ("Hyderabad, PIN: 500081") ends an address. After a bare "PIN" the rule is stricter, because it can also be a secret number.
- A UPI ID may follow ":-".
- Five or more bare digits before an address are the end of a phone number, not a house number.
- A deny-list term that partly overlaps another match is merged with it, as secrets already were.

A card directly followed by a CVV can pass the Luhn check as one longer number (about 1 in 10). Both are then masked together; the dev set counts this as one miss and one false detection. The new cases went into the dev set only. The held-out results did not change.

## Alternatives considered

- **An NER model for addresses.** Better recall on unusual formats, but it adds memory on a 512 MB instance and needs labelled Indian data. Rules anchored on the PIN code are cheap and predictable; a model can be added later as another `Detector`.
- **Masking every long number as an account.** Simple, but it would mask order numbers, ticket IDs and amounts, and break many support answers.
- **Deny-lists as regular expressions.** More flexible, but a tenant could write a pattern that is slow or matches everything. Plain terms are safe to accept from an admin form.
