# ADR-137: Registers for the accountant

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §22.12. Requirement REQ-BILL-021
- **Changed by:** ADR-139, which adds the register of
  money and when a bill was cancelled

## Context

The Tally export comes in Phase 2. Until then a lab's accountant could read bills only one at a time, so Phase 1 had no
way to give them a month's bills, discounts or refunds, or to say how old the dues are.

## Decision

1. **Four registers for one site:** bills issued, discounts approved, refunds issued, and dues by age. The first three
   cover up to 31 days in IST. Dues by age stand as of today, by payer: up to 30, 60 and 90 days, and older.
2. **A register is whole or refused.** Past 10,000 entries it asks for fewer days, because a register cut short would
   give a wrong total.
3. **A cancelled bill stays on the register,** marked, and out of the total. Bill numbers have no gaps, and a missing one
   would need explaining.
4. **The file is made in the browser** from what is on screen, as CSV or, since 23-12-2026, as an Excel workbook. No copy is kept on the server. Text that a
   spreadsheet would run as a formula is written as text. In the workbook money is a number, so columns add up.
   A small writer of our own makes it, so no library is added (ADR-027).
5. **Each reading of a period is audited** as `billing.register.viewed`, with the site, the days and the number of
   entries, because a register names many patients at once.
6. **Accounts and the lab admin read them** (`billing.register.view`), at sites where they hold the permission.

## Consequences

- The files leave Lab OS with patients' names in them, and the lab looks after them from then on.
- The columns are ours, not Tally's. Phase 2's export isn't bound by them.

## Alternatives considered

- **Files made on the server.** Rejected: they would need keeping, expiring and guarding.
- **Leaving patients' names out.** Rejected: the accountant matches bills to them.
