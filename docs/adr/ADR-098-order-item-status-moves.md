# ADR-098: Order item status moves

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.11 (status changes), REQ-ORDR-014. Builds on ADR-041
  (In process), ADR-066 (Sent out, Result received), ADR-073 (amendments) and ADR-076 (interim
  reports)

## Context

Plan §3.2 gives an ordered test its journey: Ordered → In process → Resulted → Technically
validated → Authorised → Released → Delivered, with the side paths Cancelled and Sent out → Result
received. Guide §22.11 has the modules downstream of `orders` move the status through its API,
inside their own transaction, because `orders` can't listen to their events without a dependency
cycle.

Only the first move and the send-out path were built. A visit went on showing a test as In process
after it was validated, signed and delivered, so the desk couldn't answer "is my report ready?"
from the visit, and the FHIR export called a reported test active.

## Decision

**One table of moves.** `OrderItemMove` in the orders domain names each move, the status it leads
to and the statuses it leads from. The repository makes a move with one update of the items that
are in a status it leads from. Any other item stays where it is: one already further on, a
cancelled one, one still out at a reference lab. So a step heard twice changes nothing, and no
caller reads the status before it moves it.

| Move | To | From | Made by |
|---|---|---|---|
| Start | In process | Ordered | `specimen`, as the sample is accepted |
| Send out | Sent out | In process | `orders` |
| Receive result | Result received | Sent out | `orders` |
| Result | Resulted | In process, Sent out, Result received | `results`, once every parameter has a value |
| Validate | Technically validated | those of Result, and Resulted | `results` |
| Authorise | Authorised | those of Validate, and Technically validated | `reporting`, for the validated tests a signed version carries |
| Release | Released | Authorised | `reporting`, as a delivery is queued or a print of the report comes out |
| Deliver | Delivered | Authorised, Released | `reporting`, as a delivery to the patient is sent |
| Reopen | Resulted | Technically validated, Authorised, Released, Delivered | `results`, as an amendment sends the test back |

A forward move also leads from the statuses before its own, so an item that missed a step, such
as a visit made before this record, catches up at its next one.

A sent-out test's values may be typed from the reference lab's report before the report's receipt
is recorded. Result therefore leads from Sent out too; the late receipt then changes nothing,
because Receive result leads only from Sent out. Authorise moves only the tests the signed version
carries, taken from the content that was signed, so a test validated since stays where it is.

**`OrderItems` is the API.** It gains one function for each move the modules downstream make. Each must
run inside the caller's transaction, and checks no permission: the use case calling it has checked
its own.

**Released and Delivered are the visit's.** A report is one a visit, and it goes out whole, so
release and delivery move every Authorised item of the visit. An interim report (ADR-076) moves
only the tests it was signed with; the rest follow with the final version.

**Delivered means sent to the patient.** A delivery is Queued, Sent or Failed until providers'
webhooks come (ADR-050), and the patient turnaround clock already stops at the first delivery sent
(ADR-086). A delivery to the patient or a contact on their record delivers the visit's tests; the
referring doctor's copy (ADR-080) alone leaves them Released, as the patient has nothing yet. A
report printed at the desk is Released, once the printer's device says the job came out: a print
that is queued and then fails or expires moves nothing, and nothing records the patient taking a
printed report.

**An amendment moves only the tests it reopens.** They go back to Resulted and follow the journey
again. The report's other tests keep their status, as their values didn't change.

## Consequences

- A visit shows where each test is, and the FHIR export says a signed test is completed.
- Items of visits made before this record stay as they were until their next step. No migration
  moves them: `orders` can't read the other modules' tables, and no lab is live yet.
- The status is a summary for the desk. The sample's steps, the result's revisions and the
  report's versions stay the record of who did what and when.
