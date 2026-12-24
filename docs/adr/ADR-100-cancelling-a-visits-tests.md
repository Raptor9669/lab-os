# ADR-100: Cancelling a visit's tests

- **Status:** Proposed. It adds a way for work to leave the lab's lists, so it needs the owner's
  approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.11 (the orders API cancels items, and publishes
  `OrderItemsCancelled`), §22.12, §22.16 and §22.17. Builds on ADR-055, ADR-072 and ADR-098
- **Changed by:** ADR-141, under which an amendment cancels a test its signed report carried

## Context

Plan §3.2 gives an ordered test the side path Cancelled, and guide §22.11 says "a resulted item
can't be cancelled without a recorded reason and approval". Nothing set that status. A test that
would never be done, because the patient left, the sample couldn't be taken or the doctor changed
the order, stayed on the worklists for ever, and its visit could never get a final report. A
cancelled bill gave the money back while its tests still ran.

## Decision

**Who cancels what.** The desk or the lab admin cancels one or more of a visit's tests with a
reason (`orders.visit.cancel-tests`). A test that already has all its values, Resulted or
Technically validated, is cancelled only by someone who also holds
`orders.visit.cancel-resulted-tests`, the lab admin or a signatory: holding it is the approval the
guide asks for, and their reason is the record. A test a signed report carries, Authorised or
later, is never cancelled: a signed report changes only by an amendment (ADR-073). That holds
while the report is being amended and the test is back at the bench, so the item remembers that a
signed report has carried it. A cancelled test stays cancelled.

**The record.** Each cancelled test keeps why, by whom, when, and the status it had. The visit
shows the test as Cancelled with its reason. The use case is idempotent, audited
(`orders.visit.test-cancelled`, once for each test) and announced once as `OrderItemsCancelled`.

**What the other modules do.** They see a visit through `Visits`, which now gives only the tests
still to be done, so a cancelled test is no longer anyone's work:

- `results` marks the test's result Cancelled when it hears the event: it leaves the worklists,
  takes no more values and can't be validated. A sample accepted later makes no result for it.
- `reporting` counts the visit's tests again: a report whose other tests are all validated is
  ready to sign, and no version prints a cancelled test.
- `billing` bills only the tests still to be done on a bill made afterwards, and the visit's total
  counts only those. A package stays, at its whole price, while any of its tests is still to be
  done: its price isn't split among its tests (ADR-052). A bill already issued doesn't change
  (ADR-040): the desk gives the money back with a refund (ADR-055).

**A cancelled bill cancels its visit's tests.** A visit has one bill, and a cancelled bill can't
be replaced, so cancelling it calls the visit off: in the same transaction, `billing` asks
`orders` to cancel every test of the visit no signed report carries, with the refund's reason.
The refund's approval is the approval.

**Adding a test.** A test is added by making another visit for the patient, which has its own
bill. A visit's tests are otherwise fixed when it is made, as its bill is.

## Consequences

- A visit whose remaining tests are validated gets its final report.
- A sample already collected for a cancelled test stays in the specimen lists until it is
  received or disposed of; nothing is run on it.
- A critical alert raised for a value of a test cancelled afterwards stays open until it is
  called or closed, as any alert does.
- Cancelling the last test of a visit with a draft report leaves the draft, with nothing to sign.

## Alternatives considered

- **A request and a separate approval, as refunds have.** Two screens and a queue for something a
  small lab's one admin would approve for themselves. The permission and the reason keep the
  control without the queue; a lab that wants two people gives the permission only to the
  signatory.
- **Letting modules see cancelled tests and skip them.** Every consumer would have to remember to.
- **Editing the bill.** A bill never changes (ADR-040).
