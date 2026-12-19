# ADR-094: The parallel-run comparison

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.15 (what `quality` owns in Phase 1, and its API), §22.16
  (`results` provides the values compared), REQ-QUAL-011 and REQ-QUAL-012. Builds on ADR-079
  (sensitive tests), ADR-085 (LIS verification) and ADR-093 (migrating earlier results)

## Context

Plan §9.4 makes a parallel run the first exit criterion of Phase 1: "A parallel run of at least 4
weeks with no unexplained differences in results, flags or report content". Guide §20.3 says how:
"The comparison tool matches each sample's results, flags and report content between the old
system and Lab OS, and lists every difference for someone to explain."

During the parallel run, the pilot works every sample in both systems: its old LIS, which still
signs the reports patients get, and Lab OS. Someone has to show, sample by sample, that Lab OS gave
the same values, units, flags and ranges, and explain every case where it didn't.

The two systems number samples differently. Matching on the patient, the test and the time is a
guess, and a guess can hide a difference or invent one.

## Decision

**The key is Lab OS's sample ID.** During the parallel run each tube carries Lab OS's label, and the
old LIS records Lab OS's sample ID with its own accession, in its external ID or remarks field, or
by scanning Lab OS's barcode as its accession. Each row of the old LIS's export then names the
sample. The onboarding checklist for a parallel run says so.

**A comparison is a run, kept as it was found.** The quality manager or the lab admin uploads a CSV
export of the old LIS (`quality.parallel-run.run`). Lab OS compares it with its own values at that
moment and keeps the result. A comparison is never run again: a later export is a new comparison.

- **Columns.** Required: `sample_id`, `test_code`, `parameter_code` and `value`. Optional: `unit`,
  `flag`, `range_low` and `range_high`. The lab maps its old test and parameter codes to Lab OS's
  in its export. Columns are found by their header, and extra ones are ignored.
- **Checks.** A file with an invalid row is refused whole, and the problem names each row and
  column. `sample_id` is 10 digits. `flag`, if given, is one of the flags ADR-093 takes. A range
  limit is a number. A sample, test and parameter appear together at most once in a file. A file
  has at most 20,000 rows.
- **What is compared.** For each sample the file names, each of its parameters in Lab OS against the
  file's row for it. Lab OS's value is its current one, reported to the parameter's decimals.
  - Values: numbers are equal when they are the same number (`11.20` and `11.2`), and text when it is
    the same ignoring case and spaces at the ends.
  - Units, when the row gives one, against the parameter's.
  - Flags, when the row gives one, against Lab OS's: `low` is not `critical-low`.
  - Range limits, when the row gives them, against the limits of the range Lab OS used.
- **Differences.** Each one names the sample, the test, the parameter and its kind, with the old
  system's text and Lab OS's:
  - `not-in-lab-os`: the row names a sample, test or parameter Lab OS doesn't have;
  - `not-in-earlier-system`: Lab OS has a value of a sample in the file that no row gives;
  - `not-validated`: Lab OS hasn't validated the test yet, so nothing of it is compared;
  - `value`, `unit`, `flag` and `range`, one each at most per parameter.
- **Sensitive tests** (ADR-079). Their values are never copied into a comparison. A difference of
  one shows its kind without the values, and whoever explains it looks the values up where their
  permission lets them.
- **Explaining.** The quality manager, a signatory or the lab admin explains each difference once,
  in 1 to 500 characters (`quality.parallel-run.explain`), for example "the old LIS rounds to one
  decimal" or "a typo in the old LIS, corrected". An explanation is never changed. A comparison is
  explained once every difference is, and the list of comparisons shows how many are left.
- **Records.** Each comparison keeps who ran it and when, its counts (rows, samples, values that
  matched, differences) and its differences. One audit event records each run and each
  explanation.

**Report content.** A report prints each value with its unit, flag and range, which the
comparison checks. How Lab OS lays a report out is checked by the golden baselines (ADR-029), and
that a report printed what was stored by LIS verification (ADR-085).

**Where it lives.** In `quality`, beside LIS verification. `results` already uses `quality`, so, as
for LIS verification, `quality` declares what it needs, `ComparableResults`, and `results`
provides it: the current values of the tests on given samples. It comes with `quality.qc`, which
every LIS plan includes, because every lab that moves to Lab OS runs in parallel first.

## Consequences

- The parallel run's exit criterion becomes a list a quality manager can work through and sign
  off: every comparison explained.
- The old LIS must carry Lab OS's sample ID. A lab whose LIS can't record it compares nothing, and
  its parallel run waits until someone finds a field that can, or checks samples by hand.
- Mapping the old LIS's codes to Lab OS's is the lab's work, as it is for migrating earlier results
  (ADR-093). A wrong mapping shows as differences, which is what the run is for.
- The validation pack (guide §20.2) can cite the explained comparisons as the evidence of the
  parallel run.
