# ADR-099: What staff may type for a measurement

- **Status:** Proposed. It changes what the bench may enter, so it needs the owner's and the
  pathologist's approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changed by:** ADR-104 (a value behind a limit sign is flagged where the sign settles it); ADR-144, under which a
  parameter may say why it has no number
- **Changes:** REQ-RSLT-004, implementation guide §22.16 (must always hold). Narrows ADR-044 for values entered by
  hand; analyzers' values are as ADR-044 has them

## Context

ADR-044 keeps any value of a parameter with a unit that isn't a plain number and flags it *not
numeric*. That is right for an analyzer, whose exact text, such as `<0.1` or `***`, must be kept
and looked at.

The same rule took whatever a technologist typed. In a test run, `abc` was entered for a
haemoglobin, validated, found ready to sign, and printed on the report preview as the value, with
nothing in the flag column: the report marks only values outside their range. A slip of the
keyboard could reach a patient.

## Decision

**A value typed for a parameter with a unit is a measurement:** a plain decimal number, or one
behind `<`, `>`, `<=` or `>=`, for a result beyond what the method measures. Anything else is
refused with `RESULTS_VALUE_INVALID`, naming `value` with `NotNumeric`, and the form says what it
takes.

**Nothing else changes.** A typed limit such as `<0.1` is kept and flagged *not numeric*, as
ADR-044 has it, and so is never compared with a range, validated in a batch, or used in a
calculation or a delta check. A parameter with an answer list takes its answers, a narrative its
text, and one with neither and no unit its text (ADR-067). An analyzer's value is kept whatever it
is.

## Consequences

- Free text can't be reported as a measurement by a slip.
- A lab that reports words for a measurement, such as "Haemolysed", gives the parameter an answer
  list or a narrative, or rejects the sample (ADR-063).
- Open, for the pathologist: whether the report should mark a value behind a limit sign, and
  whether a value an analyzer sent that isn't a number may be validated at all. Both change what a
  signed report shows, so neither is decided here; the report still prints such a value as it is.
