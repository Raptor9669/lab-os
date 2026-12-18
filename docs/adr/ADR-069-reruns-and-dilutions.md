# ADR-069: Reruns and dilutions

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.16 (a revision says whether it is a rerun or a dilution, and
  keeps a dilution's factor and measured value). Builds on ADR-044

## Context

Plan §3.4: "Reruns and dilutions keep the original value, the repeat value and the reason." Guide
§20.2 has September build them. Every value is already a revision that is never changed, and one
that replaces another needs a reason (ADR-044), so the original value and the reason are kept. What
is missing:

- nothing says whether a new value is a rerun of the same sample, or a correction of a mistyped
  one, so a reviewer can't tell how often a test is repeated;
- a sample above an analyzer's linear range is diluted and run again, and the bench multiplies the
  reading by the dilution by hand before typing it, where a slip goes unseen and the reading is
  lost.

## Decision

**A revision's kind.** A value is entered as an **entry**, a **rerun** or a **dilution**. A rerun
replaces a value; a dilution may be a test's first value, when the bench dilutes before running,
or replace one. Any value that replaces another needs a reason, as before. An analyzer's value that
replaces one is recorded as a rerun, since the analyzer ran the sample again.

**Dilutions.** A dilution is entered as the reading the analyzer gave on the diluted sample, with
the dilution factor: a whole number from 2 to 10,000, as in 1 in 10. The reported value is the
reading times the factor, rounded to the parameter's decimals and flagged against the range as
any value is. The revision keeps the reading and the factor beside the reported value. Only a
parameter with a unit can be diluted, and only a plain number. The multiplication is arithmetic,
not clinical logic, so it needs no source.

**What staff see.** The entry form offers the three kinds when a value is replaced, and the factor
for a dilution. A value's history marks each rerun, and each dilution with its factor and reading.
The report prints the reported value only, as it does today.

## Consequences

- The history shows how each value came about, and a reviewer can count reruns.
- A diluted value is computed once, by the server, and the reading it came from is kept.
- `RESULTS_VALUE_INVALID` names `dilutionFactor` when it is missing, outside 2 to 10,000 or given
  for a parameter that can't be diluted, and `repeat` when a rerun replaces nothing.

## Alternatives considered

- **Leaving the kind in the reason's text.** It can't be counted or checked.
- **Letting staff type the diluted result.** It keeps the slip this decision removes, and loses the
  reading.
