# ADR-149: Formulas by age and sex

- **Status:** Proposed. A pathologist confirms points 2 and 4, and approves each formula with its test, as before.
- **Date:** 2026-12-23
- **Changes:** ADR-071 (what a formula may have), ADR-103 (a corrected patient's values are read again)

## Context

Plan §3.4 names eGFR as a calculated test. Its published equations use powers, the smaller and larger of two values, and the
patient's age and sex, and none of these could be written in a formula (ADR-071).

## Decision

1. **A formula may also have** `^` for a power, `min(a, b)`, `max(a, b)`, `age`, `sex(a, b)` and `agefrom(18, a)`. A test's codes stay in
   braces, so no code is taken for one of these words. Lab OS still ships no formula: the lab writes it with its source.
2. **`age` is the completed years when the sample was collected, and `sex(a, b)` is `a` for a female patient and `b` for a male one.**
   For anyone else the value can't be calculated, and the pathologist decides what to report.
3. **`agefrom` keeps a formula for adults from being used on a child.** It goes by the youngest the patient may be, when they gave
   only a year or an age (ADR-128). A younger patient's value can't be calculated.
4. **Correcting the patient's age or sex works the value out again,** as it reads the others again. A validated test isn't
   changed: it waits to be sent back, as before.
5. **The same digits on every machine.** Whole powers are worked out in decimals and the others by Java's `StrictMath`, to 15 digits,
   far more than any test reports.

## Consequences

- A formula can't tell pregnancy, weight or race. An equation that needs them can't be written.
- The version stores the formula as text, so nothing already approved changes.

## Alternatives considered

- **eGFR as built-in code.** Its equation has changed twice since 2009; each lab would wait for a release, and the pathologist would
  approve nothing.
- **A general expression library.** It would run more than arithmetic from text a lab enters.
