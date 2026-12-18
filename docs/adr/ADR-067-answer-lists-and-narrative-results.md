# ADR-067: Answer lists and narrative results, for manual tests

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.9 (a parameter without a unit is entered as text, from its
  answer list, or as a narrative) and §22.16 (a value from an answer list carries the flags normal,
  abnormal or not in the list), and the general report template's version 4 (§10.2). Builds on
  ADR-037 and ADR-044

## Context

Guide §20.2 has August build "manual-entry screens for ESR, smears, urine, Widal and rapid cards",
because manual entry carries the parallel run wherever an analyzer isn't interfaced yet. A test
version's parameter today is either a number in a unit, compared with its reference ranges, or
free text of up to 60 characters, such as a blood group (ADR-037, ADR-044). An ESR is a number in
mm/h and is served already. The rest is not:

- a urine routine's colour, appearance, protein and sugar are graded from a short list (Nil,
  Trace, 1+, 2+…), and a Widal's antigens from a list of titres (1:20 to 1:320);
- a rapid card reads Reactive or Non-reactive, Positive or Negative;
- a peripheral smear is a pathologist's findings over several lines, often longer than 60
  characters.

Typed as free text, a grade or a titre comes back spelled several ways. Nothing flags an abnormal
one on the report, and a smear doesn't fit at all. Plan §3.4 has results entered "with ranges and
flags".

## Decision

**Answer lists.** A parameter without a unit may have an answer list: 2 to 20 answers in the order
the bench reads them, each a label of up to 40 characters, unique within the list whatever its
case, and marked abnormal or not. Which answers are abnormal is clinical content. It is part of
the test version the pathologist approves (ADR-037), with its source, like a reference range.

**Narratives.** A parameter without a unit and without an answer list may be a narrative instead:
up to 2,000 characters over several lines.

**Entering a value.** A value for an answer list must be one of its answers. Case and the
surrounding spaces don't matter, and the value is kept as the answer's own label. A value outside
the list is refused at entry: `RESULTS_VALUE_INVALID` names `value` with `Answer`. An abnormal
answer is flagged **abnormal**, and any other answer **normal**. An analyzer's value outside the
list is kept as sent and flagged **not in the list**. Like a value in another unit, it stops
technical validation until the bench enters one of the answers (`RESULTS_NOT_IN_LIST`). An
abnormal answer counts as flagged, like a value out of range: its test is validated on its own,
and the report queue counts it among the flagged. A
narrative keeps its line breaks, up to 2,000 characters; other values stay at 60 characters and
one line.

**The bench's screen.** The worklist's entry form shows a choice of the answers for an answer
list, and a box of several lines for a narrative. A test of manual parameters is entered there as
an analyzer's would be.

**The report.** An abnormal answer is marked **A** in the flag column, as a value outside its
range is marked L or H. A narrative prints with its line breaks. The general template goes to
version 4. Reports already signed keep the version they were rendered with.

## Consequences

- Urine, Widal, rapid cards and smears are entered and flagged consistently. ESR needs nothing new.
- An analyzer that reports a qualitative result, such as a urine analyzer's strip, has its value
  checked against the same list.
- Calculated values, delta checks and critical values for answer lists come with the September
  rules, if at all.
