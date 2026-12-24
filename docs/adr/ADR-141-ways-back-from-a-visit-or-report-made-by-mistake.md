# ADR-141: Ways back from a visit or a signed report made by mistake

- **Status:** Proposed. It decides what happens to a signed report and to results already read, so it needs a
  pathologist's approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-23
- **Changes:** ADR-073 (an amendment can withdraw a test, be signed as an interim, and be called off), ADR-076 (an
  interim during an amendment), ADR-100 (a test a signed report carried can be cancelled, by its amendment only),
  ADR-103 (values are read again when the patient changes, not only their details); implementation guide §10.2 (the
  general template is at version 15), §10.6, §22.11, §22.12, §22.16 and §22.17. Requirements REQ-ORDR-022,
  REQ-RSLT-031, REQ-REPT-038 to REQ-REPT-041 and REQ-BILL-029

## Context

Two patients of the same name stand at a busy desk, and the visit is made on the wrong one (`operations-audit.md`,
O3). Until now nothing undid that: a visit kept its patient, and a signed report could only be amended, so its next
version still went to the wrong person as a correction. A signatory also could not take one wrong test off a report
(O27), send the results that were right while the bench repeated the others (O26), or leave a report as it was when the
values turned out to be right.

## Decision

1. **A visit moves to the right patient, with a reason**, by the lab admin or a signatory (`orders.visit.move`). The
   visit keeps its number and its tubes keep their sample IDs; their labels are printed again.
2. **What was issued in the wrong name is settled first.** The move is refused while a bill stands (it is cancelled to
   be billed again, ADR-139) or while a signed report is in force (it is voided). What was paid on the cancelled bill
   was paid for this visit, so an advance kept from it, still untouched, follows the visit.
3. **The results are read again against the right patient**, with their age, sex and earlier results. A validated test
   is never changed: it says who it is about has changed, no one can sign it, and it is sent back and validated again.
4. **A signed report that should never have been is voided**, by a signatory with a reason that only staff see. Every
   version is voided and stays kept as it was signed. Its links stop opening at once, the patient's and the doctor's;
   the verification page says it is voided; and the export marks it `entered-in-error`. The report signed next takes
   the next number and says which version it replaces.
5. **An amendment can withdraw a test.** The test is cancelled with the amendment's reason, and every later version
   names it and says why, because a reader may still hold the version that had it. At least one test must stay: with
   none, the report is voided.
6. **A report being amended may be signed as an interim**, so results that were right don't wait for the one being
   repeated. The interim says it is an amendment and why, and so does the version that completes it.
7. **An amendment that changed nothing is called off.** The signed version stands again, only when the report prints
   the same tests with the same values, units, ranges and flags, and nothing is still at the bench.

## Consequences

- Voiding tells no one by itself: a message that names a wrong report can do harm of its own. The lab tells whoever
  had it, and ADR-142 lists them until it has.
- If a stranger opened a report meant for someone else, the lab's privacy officer decides whether to record a breach.
- A bill of supply already given in the wrong name stays in the registers as cancelled, with its number.
- A visit whose patient was marked pregnant loses that answer when it moves to someone who isn't female.
