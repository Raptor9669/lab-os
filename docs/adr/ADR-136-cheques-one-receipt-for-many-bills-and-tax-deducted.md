# ADR-136: Cheques, one receipt for many bills, and tax deducted

- **Status:** Proposed. How tax deducted is shown needs the lab's chartered accountant (see below)
- **Date:** 2026-12-22
- **Changes:** ADR-040, ADR-051, ADR-055, ADR-056, ADR-062, ADR-072, ADR-120, implementation guide §12.5, §22.10 and
  §22.12. Requirements REQ-BILL-020 and REQ-PRIC-008
- **Changed by:** ADR-139, which lets the desk split one
  payment, records tax alone, covers 1,000 bills, and reverses a receipt

## Context

A company, scheme or B2B client pays many bills with one transfer or cheque, after deducting tax. Lab OS took only
payments made on one bill at a time and no cheques (DEF-012), so such bills stayed due for ever, and holding reports for
dues would have held a corporate patient's report until their employer paid.

## Decision

1. **A payer's receipt** is one bank transfer or cheque, with a line for each bill: its money and the tax deducted. It
   covers up to 200 bills. Accounts and the lab admin record it, for bills at sites where they hold the permission.
2. **Each bill still gets payments of its own,** so dues, receipts and reports go on reading payments. They name the
   payer's receipt.
3. **A cheque pays nothing until it clears.** Its bills stay due, and take no other payment, UPI QR, refund or
   cancellation meanwhile. If the bank returns it, the reason is kept and the bills are due as before. Nothing has to be
   reversed.
4. **Tax deducted is a payment of its own kind,** `tax-deducted`. It settles the bill but is left out of collections, the
   day-end close and what can be refunded, because the lab never received it. The payer's certificate number is recorded
   when it comes, and receipts still without one can be listed.
5. **Lab OS doesn't work the tax out.** Staff enter what the payer's advice says.
6. **A number is recorded once:** a UTR among all the lab's transfers, and a cheque number for each bank, unless that
   cheque came back.
7. **A rate card can be on credit.** The reports of its bills go out while they are due, even where the lab holds reports
   for dues. No card is on credit until the lab admin says so.
8. **A bill covered by a waiting cheque isn't deleted** by the retention run.

## For the chartered accountant

- Whether tax deducted may show as *paid* on the bill, and what its receipt should say.
- Whether a cheque is acknowledged when it is handed over or when it clears. Lab OS gives receipts once it clears.

## Consequences

- A patient's cheque is recorded the same way, so the front desk can't take one alone.
- Money a payer sends beyond its bills isn't recorded. Neither is one bill paid short for good, which is a reduction of
  the bill and waits for the accountant.
- A transfer that pays bills of sites where the user has no permission is recorded by someone who has it at them all.

## Alternatives considered

- **Taking the cheque as paid, and reversing it if it returns.** Rejected: reports held for dues would go out, and an
  issued receipt would be false.
- **Lowering the bill by the tax.** Rejected: the bill's amount was right, and an issued bill never changes.
- **Accounts for payers with a running balance.** Left for Phase 2's B2B work.
