# ADR-104: Values that no one range settles

- **Status:** Proposed. It decides when a value is flagged and when a critical alert opens, so it
  needs a pathologist's approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changes:** ADR-044 and ADR-099 (a value behind a limit sign is no longer always *not
  numeric*), ADR-068 (a critical alert can open for a patient no one range applies to),
  REQ-RSLT-004, implementation guide §22.16 and §22.17. Answers the first question ADR-099 left open
- **Changed by:** ADR-128, for a patient whose age is known only by its year; ADR-129, for ranges that leave
  someone out

## Context

Two kinds of value were compared with nothing.

**A value behind a limit sign.** A glucose beyond what the method measures comes off the analyzer,
or is typed, as `>500`. ADR-044 and ADR-099 kept it and flagged it *not numeric*: no flag on the
report, no critical alert, though every possible true value is above the critical limit. The
values most likely to be critical are the ones beyond the measuring range.

**A patient no one range applies to.** A range is for a sex and an age. A patient recorded as
*other*, or of an age the version's ranges don't cover, got the flag *no range*, and with it no
critical check: a potassium far above every range's critical limit raised nothing.

A report with such values could also be signed in a batch, which the plan keeps for normal
results (§3.5): nothing said these were normal.

## Decision

**A value behind a limit sign is compared as far as the sign settles it.** `>500` says the true
value is above 500, so it is above every limit up to 500: it is flagged critical-high where the
critical high is 500 or less, high where the range's high is, and likewise for `<` against the low
limits. `>=` and `<=` settle one step less: `>=500` is not above 500 itself. Where the sign settles
nothing, such as `>5` against a high of 400, the value stays *not numeric*. The value is kept and
printed as it came, sign included, and never rounded.

A value flagged this way is a flagged value like any other: it opens a critical alert, is marked
on the report, and is validated on its own. It is still no number: it takes no part in a
calculation, and no delta check is made of it or against it.

**A patient no one range applies to is still held to critical limits.** The value is compared
with the critical limits of every range for the patient's age, whatever the sex, or of every
range of the parameter when none is for that age: beyond the tightest of them it is flagged
critical and opens an alert. This can say a value is critical and never that it is normal:
otherwise it stays *no range*. The limits used are kept with the value, as a range's are.

This errs towards an alert nobody needed, which a call settles, over one nobody got.

**A report with a value compared with no range is signed on its own.** *No range* and *not
numeric* count with the flagged values of a report, so it is never signed in a batch.

## Consequences

- An analyzer's `>` or `<` beyond a critical limit rings like any critical value.
- The report marks `>500` with H or HH. Text an analyzer sends that is no measurement, such as
  `***` or `HIGH`, is still *not numeric*; whether such a value may be validated at all stays open,
  as ADR-099 left it.
- A parameter with a unit and no range at all, by the pathologist's choice, makes its report one
  to sign on its own.
- Open, for the pathologist: `<5` against a low of 10 and a critical low of 2 is flagged low, and
  no alert opens, since the true value may be on either side of 2. And whether, for a patient no
  range applies to, the tightest critical limit of the others is the right one to ring at.
- Not decided here: that a test's ranges must cover every sex and age before its version is
  approved. Until then a lab can still approve a version with a gap; this decision only makes the
  gap ring.
