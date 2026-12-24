# ADR-055: Refunds and cancellations

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.12 (what `refund` holds, and a bill's cancellation) and §6.4
  (the refund receipt's number). Builds on ADR-040 (bills and payments), ADR-053 (discounts with
  approval) and ADR-054 (advances and dues)
- **Changed by:** ADR-136, which keeps tax deducted out of what is refunded, and refuses a refund while a
  cheque waits; ADR-139, which gives a refund a kind: refund,
  cancellation, cancellation to bill again, reversal or credit

## Context

July's billing work lists refunds (guide §20.2). The billing brief says an issued bill is never
edited: changes are cancellations or refunds with reasons, with approval, and billing publishes
`BillCancelled` and `RefundIssued`. Guide §6.4 gives refund receipts their own series per site per
financial year, under the same rules as bills. The day-end close counts refunds (plan §3.7).

Money goes back to a patient in three cases at the desk: the whole visit is called off, so the bill
is cancelled and what was paid comes back; a test on a bill paid in full can't be done, so part of
the money comes back; or a patient wants back what is left of an advance.

## Decision

**One refund, for a bill or an advance.** A refund names a bill or an advance of the lab, a method
(cash or UPI, paid back by the lab), an amount and a reason of up to 200 characters. Three kinds:

- **Cancelling a bill.** The bill is cancelled, and everything paid on it and not yet refunded comes
  back with it; nothing comes back if nothing was paid, and then no method is given. A cancelled bill
  keeps its number (§6.4), owes nothing, and takes no more payments.
- **Part of a bill paid in full.** Up to what was paid on it and not yet refunded. The bill's charge
  falls by the refund, so it stays paid in full. A bill with something due is cancelled instead, or
  paid first.
- **What is left of an advance.** Up to what is left of it; it is spent on bills no further than what
  is left after its refunds.

**Asked for, then issued with approval.** Billers ask (`billing.refund.request`: front desk, accounts
and the lab admin). Those who approve refunds (`billing.refund.approve`: accounts and the lab admin)
issue one they ask for themselves at once, as the lab admin's discounts are approved at once within
their limit (ADR-053); one the desk asks for waits until someone else who approves refunds at its
site approves or refuses it, with a note saying why. The requester may withdraw it while it waits.
A bill or an advance has at most one refund waiting, and while a cancellation waits the bill takes no
payment, so the amount asked for stays what is paid. Every check runs again, under the patient's
payments lock, when the refund is issued.

**A refund receipt, numbered when issued.** An issued refund with money in it is numbered from the
site's bill prefix, the financial year and R with five digits: `GGN1/2627/R00042`, at most 16
characters, from its own series per site and year with no gaps, as advances are (ADR-054). The site
is the bill's or the advance's. A cancellation with nothing to refund gets no number. A refund is
issued where its bill or advance was, by staff who approve refunds there.

**A bill isn't edited.** Its cancellation is the issued refund that cancels it; its refunds are
listed on it, and its view shows what was refunded and its status. Its row in `bill_due` is set to
zero when it is cancelled. A cancelled visit isn't billed again; billing a visit's changes comes
with order changes.

**Events and audit.** `RefundIssued` names the refund, its bill or advance, and its amount;
`BillCancelled` names the bill and its visit. Audit actions `billing.refund.requested`,
`.issued`, `.refused` and `.withdrawn` carry the bill or advance, the site, the amount and whether it
cancels the bill.

## Consequences

- The desk calls off a visit, or gives money back, without editing a bill, and every rupee going out
  has a reason, a numbered receipt and two people behind it, unless someone who approves refunds
  gave it.
- The day-end close counts refunds by method and by who issued them.
- A credit note under GST comes with tax invoices, when taxable lines do.

## Alternatives considered

- **Cancellation and refund as separate requests.** Rejected: cancelling a paid bill would need two
  approvals for one decision, and the bill would sit paid but cancelled between them.
- **A refund that leaves the charge unchanged.** Rejected: a bill paid in full would show money due
  again after a refund for a test not done.
- **Deleting or editing the bill on cancellation.** Rejected: an issued bill is never edited, and
  cancelled bills keep their numbers (§6.4).
