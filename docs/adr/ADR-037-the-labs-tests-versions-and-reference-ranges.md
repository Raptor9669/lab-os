# ADR-037: The lab's tests: versions, parameters and reference ranges

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.9 (what the catalogue owns, and its events). Builds on
  ADR-010 (IDs and readable numbers) and the base catalogue and mapping tool of iteration 0.4
- **Changed by:** ADR-129, which has a pathologist confirm the ages and sexes a version leaves without a range;
  ADR-145, which reads earlier results against a later version's ranges; ADR-148, which lets a lab retire a test

## Context

Iteration 1.1 (guide §20.1) starts the thin slice: one walk-in patient and one CBC. Its first
part is the lab's own test catalogue, with LOINC codes and reference ranges. Guide §22.9 lists
what it owns: `test` and `test_version` (effective-dated: name, method, units, decimals, TAT by
priority, stability limits, tube type, patient preparation), `reference_range` (by sex, age band
in days, pregnancy trimester and method; versioned), and more that later iterations need. Its
rules: a change never alters a past result, because each result points to the versions it used; a
version that has been used is never edited, only superseded; UCUM is the internal unit.
CLAUDE.md adds that clinical logic, ranges included, needs a source and the pathologist's
approval.

The base catalogue (REQ-CATL-001) gives each analyte its LOINC code and UCUM unit once, for every
lab. A CBC is one test to the desk, the bill and the report, but a dozen analytes to the analyzer
and the results.

## Decision

**A test and its versions.** A *test* is what the desk orders, the bill charges and the report
shows as one section, such as a CBC. It has the lab's own code, 1 to 16 capitals, digits and
hyphens, which never changes. Everything else about it is in its *versions*, numbered from 1:

- its name, and optionally its method and the patient's preparation;
- its tube: EDTA, serum, fluoride, citrate, heparin, urine, stool or other;
- its turnaround time in hours, routine and optionally urgent;
- its *parameters*, in report order, from 1 to 60.

**Parameters.** Each parameter is one analyte: the lab's code and name for it, the base test it is,
and so its LOINC code and UCUM unit, and, when it has a unit, the decimals it is reported to. A
parameter without a unit, such as a blood group, has no decimals and no ranges. Display units
other than UCUM, such as lakhs/cumm, come with the results rules (guide §20.2, September).

**Reference ranges.** A parameter with a unit has up to 20 ranges. Each one has the sex it applies
to (any, female or male), an age band in days, from its first day up to the day it ends or open,
a low or a high limit or both, and its *source*, such as a textbook, a kit insert or the lab's own
study. Two ranges of a parameter may not both apply to one patient: where their sexes meet (any
meets both), their age bands may not overlap. A patient whose sex is recorded as other gets only
ranges for any sex. Staff enter ages in days, months or years; the screen turns a month into
30.4375 days and a year into 365.25, rounded, so a band's edge may be a day out. Ranges by
pregnancy trimester and by method come with the results rules too.

Ranges are part of the version: changing a range is a new version, approved like any other, and a
result points to one version for its whole method, units and ranges. There is no separate range
version, nor a `RangeVersionActivated` event.

**Draft, approval and supersession.** A test has at most one open version: a *draft*.

- The lab admin or the pathologist writes it, and saves it as often as needed.
- The test has a version of its own, which every save, approval and rejection moves on, and each
  of them names the version it was based on. So a draft started from what the test was before
  another change, even one approved meanwhile, is refused rather than lost.
- Only the pathologist approves it, or rejects it with a reason. A rejected draft stays open; the
  next save makes it a draft again.
- An approved version never changes, nor do its parameters and ranges: the database refuses it.
  The latest approved version is the *active* one, from the moment of its approval, and
  supersedes the one before. The next change starts a new draft from the active version.
- Each creation, save, approval and rejection is audited. An approval publishes
  `TestVersionActivated`, with the test and the version.

The pathologist is the lab's signatory role. Who may view, write and approve tests are
permissions of their own, apart from the mapping tool's. Tests are in every LIS plan, with the
mapping tool (`catalog.tests`).

## Consequences

- Orders, results and reporting will point at a test version, never at a test, so a later version
  never changes what a past visit showed.
- A pathologist approving a CBC approves its parameters and every range at once, and sees all of
  them on one screen.
- A range fix is a new version of the whole test, which is cheap: versions are rows, and the
  editor starts from the active one.
- Rounding ages to days is the guide's model; results compare the patient's age in days at
  collection with the band.
- If accepted, guide §22.9 changes: `reference_range` is part of `test_version`, and the module
  publishes `TestVersionActivated` only.
