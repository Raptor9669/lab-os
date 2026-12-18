# ADR-075: Cumulative reports

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.2 (the general template is at version 7, and a signed version
  records the hash of the lab's report settings) and §22.17 (`report_settings`). Builds on ADR-046,
  ADR-059 and ADR-073

## Context

Plan §3.5: "Cumulative reports show trends for repeat patients (for example HbA1c or creatinine)."
A doctor reading a diabetic's HbA1c wants the last few beside it. The report already reads its
content afresh until it is signed (ADR-046), and results knows each patient's validated results.

## Decision

**The setting.** The lab admin (`reporting.report.configure`) chooses, in the report settings, how
many earlier results a report shows beside each test: none, which is the default, or 1 to 3. The
setting applies to reports rendered from then on.

**What is shown.** For each validated test on the report, the patient's latest validated results of
the same test (any version of it), collected before this one, from any of the person's records
(ADR-059). Each is a column headed by the date it was collected. In it, each parameter shows its
value as reported, with its flag, when that result has the same parameter in the same unit; else the
cell is blank, so values in different units are never set side by side. A narrative has no earlier
values. A reference interval is the current test's; an earlier value's own range isn't printed.

**Which results.** Validated ones, as delta checks use (ADR-070). A result reopened for an amendment
(ADR-073) drops out until it is validated again. A signed version keeps what it printed.

**Traceability.** The model leaves the earlier results out of its JSON when there are none, so a
report without them hashes as before and the golden baselines are unchanged. A signed version
records the SHA-256 of the settings it was rendered with, as canonical JSON, in
`report_version.configuration_hash` (guide §10.2), which until now was empty.

**Not a clinical rule.** Nothing is computed or judged: earlier values are shown as they were
reported. Trend arrows or percentage changes would be clinical logic, needing a source and
pathologist approval, and are not part of this.

## Consequences

- A repeat patient's report shows their trend with no extra step, once the lab asks.
- Each earlier column costs a query per test as a report is gathered, only when the setting is on.
- A merged duplicate's results appear on the kept record's report.

## Alternatives considered

- **A separate cumulative printout.** It would need its own template, signing and delivery, for
  values already signed on their own reports.
- **Earlier results from signed versions only.** A value validated but not yet signed on another
  visit would be left out, and reading the reports module's versions to find values is the results
  module's job done twice.
