# ADR-127: Analyzer values that come without a unit

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-044, implementation guide §22.14 and §22.16. Requirements REQ-INST-016,
  REQ-RSLT-030
- **Changed by:** ADR-144, under which a mapping may approve spellings of its unit

## Context

ASTM and HL7 let an analyzer leave the unit out, and many do. Such a value was read as if it were in the parameter's
unit. When the analyzer is set to another one, as g/L in place of g/dL, the report is wrong by ten times and nothing
says so.

## Decision

1. **The mapping says what no unit means.** The admin who maps an analyzer's test may tick that a value sent without
   a unit is in the parameter's unit, after reading the analyzer's own settings. The signatory approves that with the
   rest of the mapping. No other unit can be named: a mapping never converts.
2. **Without it, a value with no unit isn't compared.** It is kept, marked "no unit sent", and needs review. The bench
   enters it or runs it again.
3. **A unit that is sent always wins.** One that differs from the parameter's is still a mismatch, as before.
4. **The value remembers.** Its history says that its unit was assumed, so a mistake in the mapping can be traced.

## Consequences

- An analyzer that sends no units validates nothing until its mapping says what they are. That is a step in setting
  up the interface, before go-live.
- A parameter without a unit, such as a blood group, isn't affected.
- **For the pathologist to approve:** that the admin's reading of the analyzer's settings, with the signatory's
  approval, is enough evidence of the unit.

## Alternatives considered

- **Assuming the parameter's unit and warning.** Rejected: a warning on every value is soon ignored.
- **One setting for the whole analyzer.** Rejected: analyzers often send units for some tests and not for others.
