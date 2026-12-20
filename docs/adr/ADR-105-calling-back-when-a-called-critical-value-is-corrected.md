# ADR-105: Calling back when a called critical value is corrected

- **Status:** Proposed. It adds a call the lab owes, so it needs a pathologist's approval before a
  lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changes:** ADR-068 (an alert can ask for a call back), implementation guide §22.16
  (`critical_alert.corrects`). Requirement REQ-RSLT-023

## Context

ADR-068 opens an alert for a critical value, and closes it when a call reaches someone. If the
value is then found wrong, say the wrong sample was run, and is replaced by one that isn't
critical, nothing happened: the alert was closed already. The doctor had been told of a critical
value, may have acted on it, and nobody was prompted to say it was wrong.

## Decision

**A correction opens an alert of its own.** When a test's last alert closed with a call that
reached someone, and a value is then recorded that leaves the test with no critical value, a new
alert opens that names the earlier one. It is due within the lab's call time, shows on the board
with whom the earlier calls reached, escalates like any other (ADR-088), and closes when a call
reaches someone, with their read-back of the corrected value.

**It closes only with a call.** A later value doesn't close it as replaced: the call back is owed
whatever the value becomes. If the test turns critical again while it is open, the same open
alert stands, and the caller reads the values as they now are.

**One call back for each called alert.** A call back isn't itself corrected: after it, a new
critical value opens an alert as before, and its correction a new call back.

## Consequences

- A call back is owed for a correction made before validation and for one made by an amendment
  alike: both record a new value of the same result.
- An alert that closed as replaced, before anyone was reached, owes no call back: nobody was told.
- Open, for the pathologist: whether a critical value replaced by another critical value, after a
  call, should say on the board that it replaces one already called. Today it opens an ordinary
  alert, which is called like any other.
