# ADR-070: Delta checks

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.9 (a parameter's delta rule, in place of `delta_rule`) and
  §22.16 (each revision keeps the delta check made, in place of `delta_check_outcome`). Builds on
  ADR-044 and ADR-068

## Context

Guide §20.2 has September build delta checks: a value that differs from the patient's last value
of the same test by more than the lab expects is looked at before it is released, since it is
often a mislabelled sample. Results knew neither the patient nor the test across its versions, so
it could not find a patient's last value.

## Decision

**The rule.** Each parameter with a unit may carry a delta rule, approved with the test version
like its ranges: a largest change in the parameter's unit, a largest change as a percent of the
last value, or both; a window from 1 to 365 days; and its source. The limits are clinical content
the lab configures and the pathologist approves, as ranges are. A version approved before this has
no rule.

**The check.** When a value of such a parameter is recorded, by hand or from an analyzer, it is
compared with the patient's last value of the same parameter of the same test, in any version: the
current value of their latest validated test result collected within the window before this one,
in the same unit. A change beyond a limit fails the check; a percent is not checked against a last
value of 0. A value with no last value to compare passes with nothing to say.

**What is kept.** Each revision keeps the check made: the last value, its test result and when it
was collected, the rule used, and whether it failed, like the range used (ADR-044). Results now
records each test result's patient and test, as the visit and the version give them when the test
result is made. Those made before have neither, so their values are not compared, and are not
compared with.

**What staff see.** A failed check is marked on the value at the bench, with the last value and
when it was collected, and makes the test need review: it can't be validated in a batch (REQ-RSLT-006),
only on its own. The report doesn't print it.

## Consequences

- A likely mislabelled sample is stopped at the bench before the report goes out.
- Checks are deterministic: the lab sets the rule, and the server applies it the same way each
  time (no AI/ML).
- A patient's earlier results recorded before this change are outside the check.

## Alternatives considered

- **Comparing with the last value of any status.** A value not yet validated may itself be wrong.
- **A rule per test, not per parameter.** Parameters of one test change by different amounts.
