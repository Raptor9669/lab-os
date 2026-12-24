# ADR-071: Calculated parameters

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.9 (a parameter's formula, in place of `formula`) and §22.16
  (a revision of a calculated value keeps its formula and the version it is in)
- **Changed by:** ADR-149, which adds powers, `min`, `max`, age and sex

## Context

Plan §3.4: "Calculations use versioned formulas, and record the version." Guide §20.2 has September
build them. Labs report values worked out from others, such as a calculated LDL cholesterol or an
A/G ratio, and today the bench works them out by hand and types them in, where a slip goes unseen.

## Decision

**The formula.** A parameter with a unit may be calculated: its formula is arithmetic on other
parameters of the same version that have units and aren't calculated, each named by its code in
braces, as in `{TC} - {HDL} - {TG} / 5`. It takes numbers, `+ - * /` and brackets, nothing else,
and has a source. Braces keep a code with a hyphen apart from a minus. The formula is clinical
content: it is approved with the version, as ranges are, and a new formula is a new version.
Results never contain a formula of their own: the lab sets each one.

**Working it out.** When a value of an input is recorded, by hand or from an analyzer, every
calculated parameter it feeds is worked out again once all of its inputs have values. The value is computed exactly, then rounded to the parameter's decimals,
flagged against its range, and checked for critical values and deltas like any value. It is a new
revision, from the source calculated, and keeps the formula and the test version it is in, so each
value can be traced to the formula that gave it. When the inputs don't give a number, such as a division
by 0 or an input that isn't a plain number, the value recorded says it can't be calculated, which
needs review.

**At the bench.** A calculated parameter takes no value by hand, and an analyzer's value for it is
not recorded. Its value shows as calculated, with its formula.

## Consequences

- No calculated value is typed by hand, and each records the formula and version it came from.
- Formulas are parsed and worked out by the server's own small evaluator, deterministically, with no
  code run from the formula.
- A version's formulas can only use its own parameters; a value from another test is out of reach.

## Alternatives considered

- **A formula library shared across tests.** Each lab's tests name their parameters differently;
  a formula in its version keeps the approval in one place.
- **Calculating at the report.** The bench would validate values it hadn't seen.
