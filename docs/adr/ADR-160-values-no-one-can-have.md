# ADR-160: Values no one can have

- **Status:** Proposed. A pathologist sets each lab's limits; none are shipped
- **Date:** 2026-12-25
- **Changes:** ADR-037, ADR-044, ADR-068, ADR-145, implementation guide §22.9 and §22.16. Requirements REQ-CATL-022 and
  REQ-RSLT-038

## Context

The bench could enter a haemoglobin of 131 for 13.1. It was flagged critical and could be validated, so a slipped decimal point
opened a critical alert or reached a report. Reference and critical limits can't stop it: they say a value is unusual in this
patient, not that it is a mistake.

## Decision

1. **A parameter may have a lowest and a highest possible value**, either or both, in its unit, for every patient alike, with where
   they come from. The pathologist approves them with the test's version. Lab OS ships none: they are clinical content.
2. **They lie at or beyond every reference and critical limit** of the parameter, so a low, high or critical value is never taken
   for a mistake.
3. **Staff can't enter a value beyond them.** The form says what is possible. A diluted value is judged after its factor, as it is
   reported. A value behind a limit sign goes by its number.
4. **An analyzer's value beyond them is kept, flagged `impossible`** and compared with nothing. It opens no critical alert, and its
   test isn't validated until a possible value replaces it.
5. **A version without them behaves as before.** Correcting a range (ADR-145) carries the corrected version's possible values too.

## Alternatives considered

- **A warning the bench can pass.** A value that can't be true is never right to report, and people learn to click past warnings.
- **Limits built in for common tests.** They depend on the method and the unit, and need a source and a pathologist's approval.
- **Refusing the analyzer's value.** The lab would lose the record of what its analyzer sent.
