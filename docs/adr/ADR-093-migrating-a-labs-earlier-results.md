# ADR-093: Migrating a lab's earlier results

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.16 (the results module: migrated results and the API),
  REQ-RSLT-017 and REQ-RSLT-018. Builds on ADR-036 (the lab's own patient IDs and importing
  patients), ADR-070 (delta checks), ADR-075 (earlier results on the report) and ADR-091 (the
  tenant export)

## Context

Guide §20.2 puts "migration of the pilot's history" in November, before the parallel run. Plan §12
says what history: "Migrate the history that delta checks and cumulative reports need, and
reconcile during the parallel run."

A lab that moves to Lab OS keeps its earlier results in its old LIS. On its first day, without
them:

- **Delta checks** (ADR-070) compare a value with the patient's last value of the parameter. A
  patient who was last tested in the old LIS has no last value in Lab OS, so the check is skipped.
- **The cumulative report** (ADR-075) shows a patient's earlier results beside the current one. It
  would show none, and a diabetic's HbA1c trend would start again from nothing.

ADR-036 already imports a lab's patients from its old LIS, each with the *lab reference* that LIS
gave them. That is the key to match earlier results to patients.

Earlier results are not Lab OS results. Lab OS didn't collect, test, validate or sign them, so they
can't become test results with visits, samples and revisions, and nothing may report, sign or send
them as Lab OS's own.

## Decision

**Migrated results.** A migrated result is a value from the lab's earlier system, kept on its own
beside Lab OS's results. Each one holds:

- the patient;
- the test and the parameter code;
- when the sample was collected;
- the value as reported, with its unit, flag and range limits if the old system gave them;
- its *source reference*: the accession or sample number the old system gave it;
- the import that brought it.

Migrated results never change once imported, and nothing reports, signs or sends them.

**Importing.** A lab admin imports a CSV export of the old LIS (`results.history.import`, with the
`results.results` feature). Each row is one parameter's value.

- **Columns.** Required: `lab_reference`, `source_reference`, `collected_at`, `test_code`,
  `parameter_code` and `value`. Optional: `unit`, `flag`, `range_low` and `range_high`. Columns are
  found by their header, and extra ones are ignored.
- **Checks.** A file with an invalid row imports nothing. The problem names each row (counting the
  header as row 1) and column that is wrong.
  - `lab_reference` names a patient of the lab. Patients are imported first (ADR-036).
  - `source_reference` has 1 to 40 letters, digits and `/ . _ -`.
  - `collected_at` is `YYYY-MM-DD HH:MM` in India's time. It is from 2000 onwards and before the
    import.
  - `test_code` names a test with an active version, and `parameter_code` a parameter of that version.
  - For a parameter with a unit, `value` is a number and `unit` is the parameter's unit. A different
    unit is refused, not converted: the lab exports in the unit it reports in. For a parameter with
    an answer list, `value` is one of its answers. Any other `value` has at most 100 characters.
    Narrative parameters, such as a smear's findings, aren't migrated.
  - `flag`, if given, is one of `normal`, `low`, `high`, `critical-low`, `critical-high` and
    `abnormal`, or `N`, `L`, `H` and `A`. Lab OS copies it from the old system and never works one
    out.
  - `range_low` and `range_high` are numbers, and `range_low` is no more than `range_high`. They
    are given only for a parameter with a unit.
  - A source reference, test and parameter appear together at most once in a file.
- **Importing again.** A row whose source reference, test and parameter are already imported is
  left as it is, and counted. Importing the same export again changes nothing, so a lab can import
  its history in parts, or each week's results during the parallel run.
- **Size.** A file has at most 20,000 rows. A bigger export is imported in parts.
- **Records.** Each import is recorded with its counts, who ran it and when, and each migrated
  result points to it. One audit event records the import. Migrated results publish no events.
- **The list.** The lab admin sees the last 50 imports with their counts.

**What reads migrated results.**

- **Delta checks.** The patient's last value of a parameter is the latest of their validated Lab OS
  values and their migrated values. A migrated value counts only if it is a number in the
  parameter's unit, under the same rule's window. When the last value is a migrated one, the check
  says so, and the technologist sees that the value came from the earlier system.
- **Earlier results on the report.** A migrated result's values, grouped by source reference and
  test, count as one earlier result of the test. It shows beside Lab OS's earlier results, the
  latest first, up to the lab's number of earlier results. The report prints it as it prints any
  earlier result, with its date, value and flag.
- **The tenant export** (ADR-091) dumps every table of the results schema, so migrated results
  and imports are in it.

**Patients merged** (ADR-059). A migrated result stays on the patient it was imported to. The
report's earlier results take every record of the person, as they do for Lab OS's results.

## Consequences

- From its first day on Lab OS, a lab's delta checks and cumulative reports carry on from its old
  LIS's results, for the tests it exports.
- A migrated value is copied as the old system gave it, flag included, and isn't flagged again
  against Lab OS's ranges. The report doesn't mark migrated values apart from others. Whether it
  should waits for the pilot's pathologist: a change of template needs new golden baselines
  (ADR-029).
- A unit the old LIS used that Lab OS doesn't refuses the row. The lab converts its export, and
  someone checks the conversion, before importing.
- A wrong import can't yet be removed by the lab. Until the pilot shows a need, our team removes
  one by a reviewed database change, as for any data fix.
- The parallel-run comparison tool (guide §20.3) reconciles the old system's results with Lab
  OS's during the parallel run. The same source references are its key.
