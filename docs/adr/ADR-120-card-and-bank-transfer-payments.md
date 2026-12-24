# ADR-120: Card and bank transfer payments, recorded by hand

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-040 and ADR-056, implementation guide §12.5 and §22.12. Requirement REQ-BILL-018
- **Changed by:** ADR-136, which adds cheques and one receipt for many bills

## Context

Labs take cards on their own machine, and some patients pay by NEFT. Lab OS recorded neither (DEF-012), so a
bill paid that way stayed due and its report could be held. ADR-056 put cards off until a payment gateway,
but a card machine works without one.

## Decision

1. **Two more ways to pay**, for a bill, an advance or a refund: a card on the lab's own machine, and a bank
   transfer (NEFT, RTGS or IMPS) to its account. The desk records that it happened, as it does for UPI to the
   lab's QR.
2. **Each carries its reference, recorded once in the lab.** For a card, the 12-digit RRN on the charge slip.
   For a transfer, its UTR: 12 digits, or 12 to 22 letters and digits with at least one letter.
3. **A card's number never fits.** Neither format takes 13 to 19 digits, on the screen, in the server or in
   the database. Lab OS holds no card data.
4. **Card money is counted at the day-end close**, against the machine's total, as UPI is. A close from a
   client that doesn't send it counts nothing.
5. **Bank transfers are shown at the close, not counted.** They reach the bank, not the desk, and the lab
   checks them against its statement.
6. **The cash limit doesn't apply to either.**

## Consequences

- One transfer that pays many bills, as a company sends, can't be split: its UTR is taken once. That comes
  with credit accounts, as does tax deducted by a payer; both wait for the chartered accountant.
- Cheques stay out: one can bounce after it is recorded, and a payment never changes.

## Alternatives considered

- **The approval code for a card.** Rejected: its six characters repeat, so it can't show a slip was recorded
  before.
- **Counting transfers at the close.** Rejected: the desk can't see the bank account.
