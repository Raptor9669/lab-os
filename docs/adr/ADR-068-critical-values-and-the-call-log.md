# ADR-068: Critical values and the call log

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changed by:** ADR-105 (a called critical value that is corrected opens an alert for a call back); ADR-144, under
  which withdrawing a value nobody was called about closes its alert; ADR-146, which names the doctor to phone
- **Changes:** implementation guide §22.9 (critical limits sit on each reference range, replacing a
  separate `critical_limit`), §22.16 (`critical_alert` and `critical_call`, and the flags
  critical-low and critical-high) and §10.2 (the general report template's version 5). Builds on
  ADR-037, ADR-044 and ADR-067

## Context

Plan §3.5: "a list per test and age group raises an alert. Staff phone the doctor or patient within
the time the lab sets, and the call log records who was told, when, and their read-back." NABL 112A
asks for the same log, with read-back, and guide §20.2 has September build "critical values with
the call log". A test version today has reference ranges by sex and age band (ADR-037), and a value
outside its range is flagged low or high (ADR-044). Nothing marks a value as life-threatening, and
nothing makes sure someone is told.

## Decision

**Critical limits.** Each reference range may carry a critical low, a critical high or both, with
the same decimals rule as its limits. A critical low is at most the range's low limit, and a
critical high at least its high limit. They live on the range because a critical list is "per test
and age group": the range already chooses the patient's sex and age band, and the pathologist
approves both with the test version, from the same source. A parameter without a unit has none.

**Flags.** A value below the critical low is flagged **critical-low**, and one above the critical
high **critical-high**. As with the range's limits, the limit itself is not beyond it. Each
revision keeps the critical limits it was compared with, beside the range used. A critical value
is a flagged value: its test is validated on its own, and the report queue counts it among the
flagged. The report prints **LL** or **HH**, the codes HL7 v2 gives critical values.

**Alerts.** Recording a critical value opens a critical alert for its test result, in the same
transaction, unless one is open for it already: a later critical value of the same test joins the
open alert, since one call tells the doctor about both. The alert is due within the lab's call
time: 30 minutes unless the lab admin sets another, from 5 to 240. An open alert past its time is
**overdue**: the critical-calls board shows it first and marked, for whoever is on the bench, and
to the signatories and the lab admin of every site. If a later value replaces the critical one with
a value that is not critical before anyone is told, the alert closes as **replaced**, and keeps
its history.

**The call log.** Staff who see results log each call against the alert: whom they called, as
doctor, patient, relative or other; the number called; whether they reached them; and, when they
did, the read-back in the listener's own words. A call that reaches someone closes the alert as
**called**. A call that doesn't stays in the log and the alert stays open. Calls are never changed
or deleted. Logging a call takes the permission `results.critical-call.log`, held by technologists,
signatories and the lab admin; setting the call time takes `results.critical-policy.manage`, held
by the lab admin.

**Events.** `CriticalValueDetected` when an alert opens and `CriticalCallLogged` for each call, for
the clinic and reporting integrations that follow. A critical value is never held back from a
report for dues (plan §3.5); the hold that comes with reporting's dues rule reads the flag.

## Consequences

- The bench sees a critical value at once on the worklist and the test result, and the board keeps
  every alert in front of the lab until someone has been told.
- Overdue alerts are derived from the time, so no job is needed and nothing is missed while the
  server is down. Messages to an escalation contact come with October's SMS delivery (ADR-088).
- A version's ranges grow two optional limits each: an old version has none and flags as before.
- Changing a lab's call time applies to alerts opened from then on.

## Alternatives considered

- **A separate list of critical limits per test.** It would repeat the sex and age bands of the
  ranges and could disagree with them.
- **Blocking validation until the call is logged.** It would delay the very report the doctor
  needs. The board, not the validation, makes sure the call happens.
- **An alert for every critical value.** A rerun that confirms a critical value would open a
  second alert for the same news.
