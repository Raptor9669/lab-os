# ADR-103: Correcting a patient's name, sex or birth date

- **Status:** Proposed. It decides how values already recorded are read after a patient's sex or
  age changes, so it needs a pathologist's approval before a lab goes live (implementation guide
  §23.3)
- **Date:** 2026-12-20
- **Changes:** ADR-059 (a merge now needs the two records to agree on sex and birth date);
  implementation guide §22.7, §22.11, §22.16 and §22.17. Builds on ADR-044 (revisions), ADR-073
  (amendments) and ADR-101 (sending a test back)
- **Changed by:** ADR-140, which adds the patient's mobile numbers; ADR-141, which reads a visit's values again when
  it moves to another patient; ADR-145, under which a corrected range outdates a report; ADR-149, which works a
  calculated value out again

## Context

A patient's record could be given an email address and nothing else. A name misspelt at the desk,
a man taken down as a woman, or a wrong birth date could never be put right. Reference ranges,
flags and critical limits are chosen from sex and age, so a wrong record gives wrong flags on a
signed report. Each visit keeps its own copy of the patient's details, and each test result its
own copy of the sex and age, so changing the patient's record alone would correct nothing that
matters.

Merging had no guard either: two records of different sex or age could be merged, after which a
report shows one person's earlier results beside the other's.

## Decision

1. **The desk or the lab admin corrects a record** (`identity.patient.correct`): the name and sex
   as they should be, a birth date only to change it, and a reason of up to 500 characters. The
   record keeps what it said before each correction (`patient_correction`), and is found by its
   new name and still by the earlier one, which old paperwork carries. A correction that
   says what the record already says changes nothing. A record merged into another isn't
   corrected. The audit event says which of the three changed, never the values.
2. **Identity publishes `PatientCorrected`**, with the patient's ID and whether the sex or birth
   date changed. Orders hears it and gives each of that record's visits a correction
   (`visit_patient_correction`): the details the visit goes by from then on. The visit's own row
   is never changed, and still says what the desk took down that day. Orders then publishes
   `VisitPatientCorrected` for each visit it changed. It reads the record as it stands, so hearing
   twice, or out of order, ends the same.
3. **A test not yet validated is read again at once.** Results takes the visit's sex and the age
   on the day of collection, and records each value that now reads differently as a new revision
   of the same value, with the reason "The patient's sex or birth date was corrected". Critical
   limits and delta checks run on that revision as on any other. A value that reads the same gets
   no revision.
4. **A validated test is never changed by the system.** It says its values were read against the
   earlier details (`patient_corrected`), and its screen says so. Reporting refuses to sign a
   report that carries such a test (`REPORTING_PATIENT_CORRECTED`). Staff send it back to the
   bench (ADR-101), or a signatory amends a signed report (ADR-073); reopening reads it again as
   in 3, and it is validated again by a person.
5. **A signed report keeps what was signed.** The visit's copy is corrected, so the next version
   signed, an amendment, prints the corrected details. A bill keeps the name it was made with:
   bills are never rewritten.
   **Reports to amend are listed** (REQ-REPT-033). After a correction, reporting compares what the
   version in force printed with what the report would print now, and lists it for the signatories
   who may amend it when the name, sex or age differs, or when the sex or birth date was corrected
   after it was signed, since its values were read against the earlier details. A signatory amends
   it, or keeps it as signed with a reason; a later correction that leaves it wrong lists it again.
6. **Two records are merged only if they agree on sex and birth date:** the same date when both
   patients knew it, otherwise years of birth at most one apart, since an age is given in whole
   years. Otherwise the merge is refused (`IDENTITY_MERGE_DETAILS_DIFFER`), and the supervisor
   corrects the record taken down wrong first.

## Consequences

- A correction is not a way to record that a person changed their name: it says the record was
  wrong. It still works for that, and old signed reports keep the old name.
- A visit made under a duplicate record keeps that record's details after a merge (ADR-059
  rewrites nothing). To correct them, undo the merge, correct the duplicate, and merge again.
- Between a correction and the moment results hears of it, a technologist could validate a value
  read against the earlier details. Results then marks the test as in 4, so it is still caught
  before signing.
- A signing batch prepared before a correction and completed after it signs the earlier details.
  The version is checked as it is signed, so it is listed too.
- A version whose render model wasn't kept (signed before ADR-077) can't be compared, so it is
  listed after any correction, for a signatory to look at.

## Alternatives considered

- **Changing the flags of validated or signed values in place.** Refused: a validated value is
  never changed (REQ-RSLT-005), and a signed version says what was signed.
- **Asking the bench to type every value again.** Refused: retyping a 20-parameter count invites
  errors and loses the analyzer as the source.
- **Reopening validated tests automatically.** Refused: a test is reopened by a person who answers
  for it (ADR-101), never by the system.
- **Leaving visits as they were and correcting only new ones.** Refused: the visit in hand is the
  one whose report is about to carry the wrong flags.
