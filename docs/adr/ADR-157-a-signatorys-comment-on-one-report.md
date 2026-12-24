# ADR-157: A signatory's comment on one report

- **Status:** Proposed. A pathologist confirms where it prints and its heading
- **Date:** 2026-12-23
- **Changes:** ADR-131 (which left it out), ADR-046, ADR-073, ADR-106, ADR-141, implementation guide §10.6 and §22.17.
  Requirement REQ-REPT-045

## Context

A test's comment is the same for every patient (ADR-131). A pathologist who wanted to say something about one patient could only use a
narrative parameter, which has to be set up on the test beforehand and which the bench fills in. Labs expect to
write a line on the report they are signing.

## Decision

1. **A signatory writes it, on a report still to be signed.** It is one text of up to 1,000 characters on the report, printed after the tests
   under *Signatory's comment*. Whoever signs the version signs it, so it carries no other name.
2. **Nothing suggests, chooses or fills it in.** Lab OS doesn't read the results to propose words: plan §4.5 has any comment chosen by
   a result assessed as a medical device first. So comments chosen by a flag are not built.
3. **It is about the results its writer saw.** Once a test is validated after it was saved, the report isn't signed until a
   signatory saves it again or removes it.
4. **It is about one patient.** It goes when the visit moves to another patient, and when the report is voided.
5. **It changes what the report prints.** So a batch or a co-signing under way stops, an amendment with a changed comment isn't
   called off, and a signed report is amended to change it.
6. **On a sensitive report** it is withheld from those who may not see the results (ADR-079). The audit trail records who
   saved or removed it and when, never its words.

## Alternatives considered

- **A comment on each test.** More to fill in, and a remark often ties several tests together. One text can name them.
- **Ready-made phrases to pick from.** They need an approved list and its upkeep. A lab can ask for it later.
