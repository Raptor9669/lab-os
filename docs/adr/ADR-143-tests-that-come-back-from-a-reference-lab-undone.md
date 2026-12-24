# ADR-143: Tests that come back from a reference lab undone

- **Status:** Proposed
- **Date:** 2026-12-23
- **Changes:** ADR-066 (a test is sent out once, and stays with that lab); implementation guide §22.11. Requirement REQ-ORDR-024

## Context

ADR-066 sends a test out once. When the reference lab lost or refused the sample, or the bench had chosen the wrong lab, the test
stayed Sent out: it couldn't be sent again or done here, and since a sent-out test keeps its tube from being rejected, the other
tests of the tube were stuck too. Cancelled tests stayed on the list of those still out (`operations-audit.md`, O11).

## Decision

1. **The bench takes a test back with a reason**, 3 to 200 characters: it wasn't done there. The test is In process again, so it can
   be done here, sent out again, to the same lab or another, or have its sample rejected for a new one.
2. **Only until its values are entered.** After that the test is sent back on the results screen (ADR-101).
3. **What was sent stays.** The dispatch, its reason for coming back and any report received are kept; a second dispatch is a new
   record. The report names only the lab the test is with now.
4. **A test is at one reference lab at a time**, which the database keeps.
5. **A cancelled test isn't listed as out.** The lab still calls the reference lab to stop it; the system doesn't message them.

## Consequences

- The permission is the one for sending out, `orders.send-out.manage`; the step is audited as `orders.send-out.returned`.
- A report recorded against the wrong lab is kept with that dispatch and is no longer on the list of reports received.
