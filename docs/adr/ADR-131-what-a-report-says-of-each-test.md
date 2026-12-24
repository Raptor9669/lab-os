# ADR-131: What a report says of each test

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-046, ADR-077, implementation guide §10.2 and §22.9. Requirements
  REQ-CATL-019, REQ-REPT-037

## Context

Plan §3.5 and ISO 15189:2022 §7.4.1.6 ask a report for the kind of sample, for any comment the lab has defined, and to
name the patient on every page. Reports printed the tube, such as "EDTA", had no comment, never said what L or HH means,
and left the patient off the foot of previews and letterhead copies.

## Decision

1. **A comment is a fixed text on the test's version.** It has a source and the pathologist approves it with the version.
   It prints under the test's values, the same for every patient.
2. **Nothing chooses it.** No rule looks at a value and picks a comment: that would interpret a result, and plan §4.5 has it
   assessed as a medical device first. Words about one patient go in a narrative parameter (ADR-067).
3. **The sample is named as the base catalogue names it,** with the tube when the name doesn't say it, and when it was
   taken if the test asks (ADR-130): "Plasma specimen (fluoride), 2 h after a meal".
4. **A key under the tests** says what each mark used means. A report without marks has none.
5. **The foot of every page** names the patient, their number and the visit, on every copy.

## Consequences

- The general template is at version 14. Signed reports stay as they were signed.
- A report being co-signed while this is installed is signed again from the start, since what it prints has changed.
- **For the pathologist to approve:** the layout, the words of the key, and each test's comment.

## Alternatives considered

- **A comment typed for each report by its signatory.** Not then: a narrative parameter did it, with the bench's checks.
  ADR-157 adds it.
- **Printing the key on every report.** Rejected: most have no marks, and the page is small.
