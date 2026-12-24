# ADR-156: Clients' running accounts and statements

- **Status:** Proposed. The lab's chartered accountant confirms points 3 and 6 before a lab sends statements
- **Date:** 2026-12-23
- **Changes:** ADR-136 (which left a payer's running balance for later), ADR-137 (registers), ADR-150 (what needs attention),
  ADR-153 (a card's client), implementation guide §22.10 and §22.12. Requirements REQ-BILL-031 and REQ-PRIC-010

## Context

The plan puts credit accounts in Phase 1. A company or hospital on credit has many bills a month, and pays some of them with
tax deducted. Lab OS listed what each rate card's payer owes, but gave nothing to send it: no opening balance, no list of what was billed
and paid, and no balance that both sides could agree. Accounts are the bills on a rate card, and a bill knew its card only by name,
so renaming a card split its account.

## Decision

1. **A client's account is worked out, not kept.** It is the bills on its rate card and everything that changed what is due on them: payments,
   tax deducted, payments reversed, credits and cancellations. Nothing new can disagree with the bills, and the account ends at
   the sum of what they say is due. A refund that gives money back leaves its bill as it stands, so it isn't in it.
2. **A statement is of one site** over up to 31 days, with that site's address and GSTIN at its head: the balance brought forward, each
   movement and the balance due. It is printed from the screen or saved as a file. Up to 10,000 entries, whole or not at all.
3. **A statement isn't a bill.** Each visit keeps its own Bill of Supply, and the statement says so. Lab OS makes no combined bill and
   no tax invoice: the accountant first says whether anything the lab sells is taxable.
4. **It names patients, never their tests.** An employer that pays for its staff mustn't learn what they were tested for from the
   statement. The bill, which has the tests, goes to whom the lab gives it.
5. **A bill keeps its card's ID**, so an account survives a new name. Older bills count for the card that has their name.
6. **A limit warns and stops nothing.** The lab admin may give a card on credit a limit. Accounts and the lab admin see who is over
   it on the list and under *Needs attention*. The desk isn't stopped, because the person in front of it is a patient.
7. **Those who read the registers read accounts,** at the sites where they may. Reading a statement is recorded.

## Consequences

- A payment is counted on the day it was recorded, so a statement made again later for the same days shows the same entries, except
  that a cheque appears once it clears.
- What a client owes over all sites is on the list, and each site has its own statement.
- Money a client sends beyond its bills still isn't taken (ADR-136). Holding it needs the accountant's word on how it is acknowledged.

## Alternatives considered

- **A ledger table with a running balance.** It would be a second record of the same money, to be kept in step with every
  payment, reversal and credit.
- **Refusing visits over the limit.** Rejected for point 6's reason; a lab can retire the card.
- **Sending the statement from Lab OS.** It waits for staff email, which has no provider yet.
