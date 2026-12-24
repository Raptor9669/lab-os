# ADR-153: Whom a bill is made out to, and correcting a visit's rate card

- **Status:** Proposed. The lab's chartered accountant confirms point 1.
- **Date:** 2026-12-23
- **Changes:** ADR-051 (rate cards), ADR-135 (what a bill says), ADR-139 (billing again)

## Context

A company's or hospital's bill named only its rate card, so its accounts department had no legal name, address or GSTIN to go
by. And a visit booked on the wrong card could be put right only by cancelling its tests and booking them again, which
lost finished work (audit finding O20).

## Decision

1. **A rate card may carry its client's legal name, address and GSTIN.** A bill copies them when it is issued, as it copies the
   lab's own details, and the bill register gives the GSTIN. The document stays a Bill of Supply.
2. **The desk or the lab admin corrects a visit's rate card, with a reason, while no bill stands.** Its live tests and packages take
   the prices in effect now. A bill never changes, so a billed visit's bill is cancelled to be billed again first (ADR-139), which
   keeps the tests. The database takes a changed price only in the transaction that records its correction.
3. **The same card may be chosen again**, for a price corrected on the card after the visit was made.
4. **Billing answers whether a bill stands** through `VisitRepriceCheck`, as it does for a visit's move, so orders
   still knows nothing of billing.

## Consequences

- A discount asked for at the old total is refused at billing and asked for again, as when tests change (ADR-053).
- Bills issued before this keep naming only the rate card.
- A test since retired, or with no price on the right card, stops the correction, and the screen names it.
