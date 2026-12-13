# ADR-023: Patient candidates come through B-tree indexes; pg_trgm only scores

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.7 ("Candidates come from trigram similarity (`pg_trgm`) within blocking keys"); plan §11 "Identity" (pg_trgm fuzzy matching)

## Context

Every tenant table has row-level security (ADR-005). Under row-level security, PostgreSQL uses an operator as an index condition only if the operator is marked `LEAKPROOF`, because otherwise it could reveal rows the policy hides. pg_trgm's similarity operators are not leakproof. Their GIN and GiST indexes therefore go unused, and every trigram search or match scans the table.

That is acceptable with hundreds of patients, but not with the millions a chain lab builds up.

## Decision

- **Finding candidates.** Every patient lookup and every likely-duplicate check finds its candidates through B-tree indexes, which row-level security does not block:
  - **Name tokens:** each word of a name, normalised (ICU transliteration to Latin, Hindi schwa deletion, the usual Indian spelling variants folded), is stored in every form it may be typed in, and searched by prefix range.
  - **Mobile numbers:** exact match.
  - **Matching blocks:** patients of the same sex born within the birth-year tolerance who share a name token or the pincode, and patients who share a mobile number.
- **Scoring.** pg_trgm ranks and scores the candidates those lookups return. The weights and thresholds stay versioned configuration (plan §6.1 principle 10).
- Nothing is merged automatically, as before.

## Consequences

- Search and matching use indexes at any size, with row-level security still in force.
- Recall depends on the normalisation and folding rules. A typo inside a word finds the patient only through another key, such as the mobile number, the patient ID or a second name word. The rules need tests in both scripts, and they have them (REQ-IDEN-002, REQ-IDEN-005).
- Each patient has extra rows in `identity.patient_name_token`, written in the same transaction as the patient.

**If accepted:** update the matching bullets in guide §22.7 and the identity line in plan §11.
