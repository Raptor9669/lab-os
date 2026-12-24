# ADR-113: Panels

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-052 (which put panels off) and ADR-078 (what order a report's tests print in);
  implementation guide §10.2, §22.9, §22.11 and §22.17. Requirements REQ-CATL-015, REQ-ORDR-020 and
  REQ-REPT-034

## Context

Plan §8 gives `catalog` "tests, panels and packages". A lab reports some tests as one group, such as the
liver function tests, whoever ordered them and however. A package is something else: it is what is
ordered and priced together.

## Decision

1. **A panel is a code, a heading and 2 to 30 of the lab's tests, in order.** It has no price, range or
   rule of its own, so the lab admin keeps it (`catalog.panel.manage`) without the pathologist's
   approval. Its code never changes, and it is retired, never deleted. It keeps the same rules as a
   package, in the same code.
2. **At the desk, choosing a panel adds its tests**, each at its own price. A lab that wants one price
   makes a package.
3. **A visit has a panel when it has every test of it**, whether they were chosen by the panel, one by
   one or in a package. This is worked out once, when the visit is made. A test two panels could take goes
   to the one with more tests, then to the first by code, so the outcome never depends on chance.
4. **The visit keeps the panel's code and heading as they were.** Changing or retiring a panel changes no
   visit or report. A test added later (ADR-112) joins no panel, and a cancelled test only leaves the
   others under the heading.
5. **The report prints a panel's tests together under its heading**, where the first of them is. When the
   lab lays reports out by department, a panel is kept together within each department, and its heading is
   repeated if it spans two. Template `general` is at version 13.

The desk can't see the catalogue, so `orders` lists the panels a visit can have to those who make visits.

## Consequences

- A report without a panel renders and hashes as before.
- A visit made before a panel existed never gets its heading.
- A part of a panel prints without the heading, because a heading would suggest the whole was done.
- A package's own name isn't printed on the report: it is commercial, not clinical.
