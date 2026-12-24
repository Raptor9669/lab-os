# ADR-112: Reflex tests

- **Status:** Proposed. The rules themselves are clinical content: each is approved by the pathologist
  with its test's version (implementation guide §23.3)
- **Date:** 2026-12-22
- **Changes:** ADR-037 (a version's parameters), ADR-041 (what a sample carries), ADR-053 and ADR-072
  (a visit's bills); implementation guide §22.9, §22.11, §22.12, §22.13, §22.14 and §22.16. Requirements
  REQ-CATL-014, REQ-ORDR-019, REQ-SPEC-019, REQ-BILL-017, REQ-RSLT-027 and REQ-RSLT-028

## Context

Plan §3.4: "Reflex and add-on tests (for example FT4 when TSH is abnormal) run only within sample
stability, with approval and billing." Until now a test was added by making another visit, a sample's
tests never changed once labelled, and a visit had one bill.

## Decision

1. **A rule belongs to a parameter of a test's version**, and is approved with it: another of the lab's
   tests, whether it is for any abnormal value or for one under or over given limits, and a source. A
   parameter has at most five, each for a different test. A parameter reported as free text has none.
2. **A rule is read when the test is technically validated**, not when a value is entered, so a value
   that is rerun proposes nothing. A value nobody could compare, because no range applies, it isn't a
   number or its unit is wrong, calls for nothing. A value behind a limit sign counts when the sign
   settles it. Nothing is proposed when the visit has, or had, the test, or the test can't be ordered.
3. **A signatory approves or declines each proposal** (`results.reflex-order.decide`). Declining needs a
   reason. The proposal is withdrawn when its value goes back to the bench or its test is cancelled. The
   report's screen warns the signatory of proposals still waiting; they don't block signing.
4. **Approving adds the test in one transaction** to the visit, to a sample and to the bench's work:
   - *Sample.* An accepted sample of the visit in the test's tube, and no older since collection than the
     test's fewest stability hours. The sample has been handled, so the temperature it was sent at no
     longer says how it was kept. A test without stability limits is refused.
   - *Price.* The price now on the visit's own rate card, or the walk-in price.
   - *Report.* Refused once every test of the visit is on a signed report. The signatory amends the
     report by sending the test back, which withdraws the proposal; validating it proposes it again.
5. **A test added after the visit was billed gets a supplementary bill**, in the same number series. A
   bill charges only what no earlier bill of the visit charged, and takes no discount. A visit's dues are
   the sum of its bills, and it counts as not billed while a test of it has no bill.
6. **A discount no longer bills a visit whose tests changed since it was given.** The desk withdraws it
   and asks again. The discount was a part of a total that no longer exists.
7. **A sensitive test's value isn't in the list of proposals**; it is seen by opening the test, which is
   audited (ADR-079).

## Consequences

- A lab that wants reflex tests sets stability limits on the tests its rules add.
- Nobody asks the patient before the test is added and billed. A lab whose consent form or price list
  doesn't cover reflex tests declines the proposal and calls the patient first.
- An add-on asked for by the patient or doctor is still another visit. `AddedTests` and `SampleTests`
  give that a place to build on.
