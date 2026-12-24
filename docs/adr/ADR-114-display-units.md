# ADR-114: Display units

- **Status:** Proposed. Each lab's choice is clinical content: the pathologist approves it with the
  test's version (implementation guide §23.3)
- **Date:** 2026-12-22
- **Changes:** ADR-037, ADR-044 and ADR-046, which put display units off; implementation guide §10.2,
  §22.9 and §22.17. Requirements REQ-CATL-016 and REQ-REPT-035

## Context

Plan §3.8: "Many labs report platelets in "lakhs/cumm" and counts in "cells/cumm". Display units and
number formats are set per lab, while UCUM stays the internal unit." Guide §22.9 asks that display
conversions are exact and tested.

## Decision

1. **A parameter of a test's version may have a display unit**, approved with the version. A past result
   points to its version, so a later choice never changes what an old report says.
2. **The conversions are a short list in code, not something a lab types.** Lakhs/cumm and cells/cumm for
   counts in 10*3/uL, and millions/cumm for counts in 10*6/uL. One cumm is one cubic millimetre, which is
   one microlitre, and a lakh is 100,000, so each only moves the decimal point. Nothing is rounded, and
   there is no factor to get wrong.
3. **The number format goes with the unit.** Digits are grouped as India groups them: 7,500 and
   1,50,000 cells/cumm. Values in other units print as before.
4. **Everything but the report stays in the UCUM unit:** what analyzers send, what the bench types, ranges,
   flags, delta checks, critical limits, formulas, exports. The bench and the person making a critical
   call see the printed value beside it, so they say the number the doctor will read.
5. **A line of a report is in one unit.** Its value, range and earlier values are converted together. If one
   of them isn't a plain number, or a number behind a limit sign, the whole line stays in the UCUM unit.

## Consequences

- A lab changes a unit by approving a new version, as for a range.
- An amended report whose test was validated on an older version keeps that version's unit.
- Units that are not a power of ten apart, such as mg/dL and mmol/L, are not offered. They need rounding
  rules and a source for each analyte, so they would be another decision.
