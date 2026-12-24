# ADR-119: An optional ABHA number and address on the patient's record

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §22.7. Requirement REQ-IDEN-016

## Context

Plan §8 puts an optional ABHA in Phase 1 registration, and §4.2 names it as what to use in place of an
Aadhaar number, which is never stored. Verifying an ABHA with ABDM, linking records to it and fetching a
profile are the ABDM milestones of Phase 2. Until then a patient who gives their ABHA has nowhere to have it
written down.

## Decision

1. **As given, both optional.** The 14-digit number and the address, at registration, later, or in an import.
   No screen asks again and nothing waits for one.
2. **Not verified, and the contract says so.** Only the form is checked. We don't check a check
   digit, since we have no ABDM source for one to cite.
3. **An Aadhaar number in either field is refused as one**, with the same check as free text.
4. **One patient a lab.** Registering, or changing a record, refuses an ABHA another unmerged record of the
   lab has, and the desk searches for it instead. The database doesn't enforce it: an import keeps what
   the old LIS had, and undoing a merge can leave two records with the same one.
5. **Search finds by it exactly.** Another lab's patients are never compared (plan §10).
6. **Audited without it**, only which parts are on the record.

## Consequences

- In the tenant's FHIR export the two are identifiers under our own `urn:labos:` systems. ABDM's systems
  come with its profiles.
- Phase 2 needs a "verified with ABDM on" beside them before anything is sent under an ABHA.

## Alternatives considered

- **Waiting for ABDM.** Rejected: the plan asks for the field now, and patients already carry the card.
- **Scoring it in duplicate matching.** Rejected: an exact, unique identifier is a lookup, not a score.
