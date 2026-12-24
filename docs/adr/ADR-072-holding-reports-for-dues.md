# ADR-072: Holding reports for dues

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.17 (the delivery settings say whether reports are held for
  dues). Builds on ADR-050 and ADR-068
- **Changed by:** ADR-136, which doesn't hold the reports of a rate card on credit; ADR-139, which holds a visit on
  credit until it is billed; ADR-142, which sends a held report once what held it ends

## Context

Plan §3.5: "A report may be held for dues, but critical results never are." Guide §20.2 has
September build it. Many labs don't hand over a report until the bill is paid, and today a signed
report goes out on its own, and the desk can send it, whatever is due.

## Decision

**The setting.** The lab admin chooses, with the other delivery settings, whether reports are held
for dues. It is off unless they turn it on.

**What is held.** While it is on, a signed report whose visit's bill still has something due is
held: it doesn't go out on its own, and the desk can't send its link
(`REPORTING_REPORT_HELD_FOR_DUES`). The visit's screen says it is held and what is due. A report
with a critical value is never held (ADR-068). Billing says how a visit's bill stands: billed with
something or nothing due, not billed, or cancelled. A visit that isn't billed, or whose bill was
cancelled, isn't paid for, so its report is held too and the screen says why. (Revised 2026-12-20:
at first a visit with no bill had nothing due, which made not billing a visit, or cancelling its
bill, the way round the hold.)

**Release.** When a payment clears the bill, a held report goes out on its own as it would have
when it was signed, if the lab sends reports on their own and it hasn't gone already. The desk can
send it from then on. Releasing a held report before it is paid, for a reason, is left for a later
decision.

## Consequences

- A lab that collects on handover can sign reports as soon as they are ready and still collect.
- A patient with a critical value is told whatever they owe.
- A lab that holds reports must bill every visit before its report can go out, a free one at ₹0.
  A lab that bills some payers later, such as a company each month, can't hold reports for dues
  until credit accounts are built.
- Reports signed before the lab turned holding on are held too, from then on, until paid.

## Alternatives considered

- **Holding at signing.** The pathologist's work would wait on the desk's.
- **Holding only reports sent on their own.** The desk could send a held report by mistake.
