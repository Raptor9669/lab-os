# ADR-139: Correcting bills and payments, and closing the gaps in a day's money

- **Status:** Proposed. How a reversal, a credit and a bill made again are shown needs the lab's chartered
  accountant (see below)
- **Date:** 2026-12-23
- **Changes:** ADR-040, ADR-054, ADR-055, ADR-056, ADR-072, ADR-136, ADR-137 and implementation guide §22.12.
  Requirements REQ-BILL-012, REQ-BILL-013, REQ-BILL-020, REQ-BILL-021 and REQ-BILL-022 to REQ-BILL-028
- **Changed by:** ADR-141, which moves an advance with its visit; ADR-153, which corrects a rate card before a visit
  is billed again

## Context

The operations audit of 23-12-2026 (`operations-audit.md`, O5 and O20 to O24) found that everyday mistakes had no way
back. A payment typed as ₹450 for ₹50 left nothing due for ever. Cancelling a bill to fix its rate card also cancelled
finished tests, and the visit could then never be billed. A due could not be lowered. One UPI payment could not cover a
couple's two bills. Visits never billed were on no list, and those on credit gave out their reports unbilled. The
registers did not show money received, so nothing tied to the bank.

## Decision

1. **A refund has a kind.** All five share ADR-055's reason, approval, one-waiting rule and audit.

   | Kind | What it does | Money handed over | Number |
   | --- | --- | --- | --- |
   | `refund` | Gives back part of a paid bill, or what is left of an advance | Yes | R series |
   | `cancellation` | Cancels the bill **and its tests**, giving back all that was paid | If any was paid | R series, with money |
   | `rebill` | Cancels the bill so its tests can be billed again | No: it becomes an advance | None |
   | `reversal` | Takes one payment off the bill, as if it was never recorded | No | None |
   | `credit` | Lowers what is due | No | R series |

2. **A reversal puts the due back.** The payment stays on the bill, marked, and no longer counts as paid. Its reference
   may be recorded again. It counts as money out in the day of whoever *took* the payment, so their till matches what
   they hold. It is refused once some of the payment was given back, for gateway UPI (the gateway's record stands) and
   for a payer's receipt, which is reversed whole.
3. **A bill made again keeps the tests.** The old bill stays as cancelled and the new one says which it replaces. What
   was paid moves to an advance of the method `moved`, which no day close or money register counts again. A discount is
   withdrawn, because it was approved for the old total. Until the visit is billed again its report is held as not
   billed.
4. **A credit is a refund without money**, at most what is due. It covers a test cancelled on an unpaid bill and a due
   nobody will pay. When it settles the visit, a report held for dues is released.
5. **One payment may pay several bills.** The desk splits a UPI or card payment over 2 to 20 bills under one reference,
   as a payer's receipt (ADR-136). A payer's receipt may cover 1,000 bills, may be UPI or card, or may be tax deducted
   alone when that is learned of after the money.
6. **A payer's receipt can be reversed** by someone who also approves refunds, for the wrong bills or money the bank
   took back.
7. **Being unbilled comes before being on credit.** A report is held while any of its visit's tests is on no bill,
   whoever pays. The desk has a list of such visits, and the day close says how many there are.
8. **A register of money** lists every payment, advance, refund and reversal at a site, with its method and reference,
   and gateway UPI. The bills register says when a cancelled bill was cancelled.
9. **The till.** A close may start with a float, and says what was banked, handed over and to whom; the rest opens the
   next day. A new permission, `billing.close.manage` (accounts and the lab admin), closes the day of someone who can't,
   always with a reason, and both names are kept. A refund counts in the approver's day when they hand the money back.
10. **The amount is never filled in** on the payment form, so a part payment isn't recorded as the whole.

## What the chartered accountant confirms

- That a reversal needs no number or document of its own.
- That a credit and a write-off may share the refund series, and what the document is called for an exempt supply.
- That a replacement bill needs only the number of the bill it replaces, and in which month each is reported.

Until then the choices above stand, because each keeps the earlier record and adds to it.

## Consequences

- `refund.cancels_bill` is gone: the migration turns it into a kind, and the API takes `kind` instead of `cancelBill`.
- The collection view the owner's figures read counts a reversal against the day of the payment.
- A lab that gave out credit visits' reports before billing them must now bill first. Prices are fixed
  when the visit is made, so that is one press.
