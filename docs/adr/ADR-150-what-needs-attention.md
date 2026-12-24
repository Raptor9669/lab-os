# ADR-150: What needs attention, and events given up on

- **Status:** Proposed. The owner decides whether any of it is also sent to a phone or by email.
- **Date:** 2026-12-23
- **Changes:** ADR-033 and ADR-034 (who is told of a time limit), ADR-048 (a certificate's end), ADR-146 (what our team sees)

## Context

The operations audit of 23 December 2026 found that some work reached nobody: a breach with six hours to report, a rights
request near its limit, a signing certificate about to end, and what a new lab still had to set up. An event a listener failed
for a day was only written to the server's log.

## Decision

1. **One list, "Needs attention".** Each module adds what it knows through `AttentionSource`, and only for staff who may act on
   it. Every screen's header shows how many kinds wait; the page links each to the screen that deals with it. No item
   names a patient.
2. **It is worked out on each request**, and nothing is stored, so an item goes when its cause does.
3. **The header asks again when staff change screen**, not on a timer, which would keep an unattended PC signed in.
4. **A signing certificate is warned about 30 days before it ends**, to its signatory and to the lab admin.
5. **Events given up on are listed in the ops console**, by lab, event and listener, for our team to deliver again once the cause
   is fixed. Doing so is in the lab's audit trail. Listeners are idempotent, so a second delivery does no harm.

## Consequences

- Someone who doesn't open Lab OS isn't told. The lab keeps no staff mobile numbers, and sending by email needs the owner's decision.
- An alert to our own team outside the console needs monitoring, which comes with hosting. Until then the server's error log is
  the only push.
