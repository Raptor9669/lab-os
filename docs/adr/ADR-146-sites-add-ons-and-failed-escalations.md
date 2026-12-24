# ADR-146: Sites, add-ons and compliance features, and escalations that fail

- **Status:** Proposed. The owner decides points 3 and 4; a pathologist confirms point 6.
- **Date:** 2026-12-23
- **Changes:** ADR-035 (operators manage sites and overrides), ADR-008 (compliance features come with the feature they belong to),
  ADR-088 (a second contact, and what became of each message), ADR-068 (the board names the doctor to phone), ADR-045 (a site's
  state can be corrected), REQ-SAAS-005, REQ-PLAT-031, REQ-SAAS-013, REQ-SAAS-014 and REQ-RSLT-036
- **Changed by:** ADR-150, which lists events our team must deliver again

## Context

The operations audit of 23 December 2026 found four gaps in running the service. A lab's second site, a site's new name or its wrong
state needed a developer (O28). Add-ons and agreed limits (plan §5.3) existed in code that only tests called, and a newer version of
a lab's own plan waited for its renewal (O29). QC, NABL control and LIS verification were ordinary plan features, so a lab on an older
version lacked them, against REQ-SAAS-005 (O30). And an overdue critical alert counted as escalated once its SMS was queued, though
the SMS might fail (O31).

## Decision

1. **Our own team adds and changes a lab's sites, in the ops console.** They add one, rename it, correct its state and PIN code, close
   it, and open it again. The code never changes, because it starts the site's visit and bill numbers. Labs still give the details
   their documents print themselves (REQ-PLAT-022).
2. **Another state means that state's rule-pack from then on.** The site's registration number and GSTIN came from the old state, so
   they are cleared and the lab admin gives the new ones. Documents already issued keep what they printed. A closed site takes no new
   visit, and work under way there is finished as before. The lab's only open site can't be closed.
3. **Operators give add-ons and agreed limits, with a reason and, if agreed, an end.** The later one of the same feature or limit
   counts. Ending one lets the plan decide again. A move that would wait for the renewal may start at once, but only when the lab keeps
   every feature and no limit falls: a term paid for is never cut.
4. **A compliance feature comes with the LIS feature it serves.** The module declares it so, and every lab that has results has QC,
   accreditation and LIS verification, whatever version of its plan it is on. Published versions stay as they are. No override adds or
   removes a compliance feature.
5. **A renewal outlives a cancelled move.** A term paid for while a lower plan waited stays paid when the lab goes back to its plan.
6. **A failed escalation goes to a second contact, and the board says so.** The lab may name a second contact, with another number.
   When the first one's SMS fails for good, about 16 minutes after its first attempt, an alert still open is sent to the second. The board
   shows each SMS and whether it failed, and says plainly when none got through. It also names the referring doctor and the number the
   lab has for them, because that call closes most alerts.

## Consequences

- The number of sites a plan includes (plan §5.2) isn't enforced: only our own team adds one, and knows the contract.
- A lab on the Comply plan, which has no results, has no compliance feature of the LIS.
- "Sent" means the provider took the message. Whether it reached the phone needs the provider's delivery reports (guide §12.2).
- Whether a second contact should also be told when the first doesn't act is open: pilots will say.
