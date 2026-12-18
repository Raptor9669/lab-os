# ADR-074: Correcting a visit's referring doctor

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.11 (a visit's referring doctor can be corrected, and its
  corrections are kept). Builds on ADR-057 and ADR-073

## Context

ADR-057 copies the referring practitioner onto the visit as they were, and says "Correcting the
referring doctor of a visit comes with report amendments." The desk picks the wrong doctor of two
with the same name, or names one for a patient who came on their own, and the report then prints
the wrong "Referred by".

## Decision

**The correction.** The desk or the lab admin (`orders.visit.correct`) names another practitioner
from the lab's index, or nobody, with a reason of up to 500 characters. The visit names them, as
they are in the index then, from that moment. Naming the doctor the visit names already is refused
(`Unchanged`), as is a practitioner the lab doesn't have (`Unknown`).

**The record.** Each correction is kept in `referrer_correction`, never changed: who the visit named
before and names now, each with their name and qualification as they were, the reason, who
corrected it and when. The visit shows its corrections in order. The audit trail names the
correction and both practitioners' IDs; the reason stays with the correction.

**The report.** A report not yet signed reads the visit afresh, so it shows the correction at once.
A signed report changes only when a signatory amends it (ADR-073): the visit's screen says so where
the correction is made, and the amendment, which reopens no test, prints the corrected doctor.

## Consequences

- A wrong "Referred by" is corrected without touching the visit's tests, bill or samples.
- Who was named before is never lost.
- Correcting a signed report takes two people's steps, the desk's and a signatory's, as it should.

## Alternatives considered

- **Amending the report starts the correction.** A signatory would be choosing the referring doctor,
  which is the desk's knowledge.
- **A new visit.** The bill, samples and results would have to move with it.
