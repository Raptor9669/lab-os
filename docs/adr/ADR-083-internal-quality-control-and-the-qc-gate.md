# ADR-083: Internal quality control and the QC gate

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §22.15 (what `quality` owns in Phase 1, and its API) and §22.16
  (validation waits for the QC gate). Builds on ADR-043 and ADR-044
- **Changed by:** ADR-126, which lists the results released since the last good run; ADR-145, under which the gate
  also looks for quality control that is missing

## Context

Plan §3.2: "Start of day: maintenance, calibration where due, then internal QC at the levels the
lab defines (usually two) before patient samples. A Westgard rule violation blocks release of that
test on that analyzer until someone resolves and documents it." ISO 15189:2022 §7.3.7.2 and NABL
112A ask for internal QC with Levey-Jennings charts and Westgard rules, and plan §5.3 puts them in
every LIS plan. Guide §22.15 gives `quality` the materials, the lab's own targets, the results, the
rules chosen for each test and the violations, and says "a rejection-rule violation blocks
validation of that test on that analyzer until someone resolves and documents it".

## Decision

**Materials.** A control material is the lab's name for it, its lot, its level (1 to 6, as the
manufacturer numbers them) and its expiry date. A signatory or the quality manager adds one when a
new lot is opened, and retires it when the lot is finished. A retired material, or one past its
expiry on the day of a run, takes no results.

**Targets.** A target is the lab's own mean and standard deviation for one parameter of one test,
on one analyzer, with one material, so with its lot: the lab works them out from its own runs and
records how, for example "20 runs, 1 to 20 December". Only numeric parameters the analyzer measures,
by an approved mapping (ADR-043), take targets, in the parameter's unit. Setting a target replaces
the one before; each result keeps the target it was compared with.

**Runs.** A technologist records a QC run: the analyzer, the test, when it was run, and a value for
each material and parameter run, each of which must have a target. Values from analyzers, read from
their QC messages, come later; today they are entered.

**Westgard rules.** Each value is compared with its target as z = (value − mean) / SD, and the run
is checked against the rules of Westgard, Barry, Hunt and Groth (Clin Chem 1981;27:493–501), as
they apply them:

| Rule | Fails when | Kind |
|---|---|---|
| 1-2s | a value is more than 2 SD from the mean | warning |
| 1-3s | a value is more than 3 SD from the mean | rejection |
| 2-2s | two values more than 2 SD on the same side: two materials in the run, or a material's value and its last before | rejection |
| R-4s | in the run, one material more than 2 SD above and another more than 2 SD below | rejection |
| 4-1s | four values in a row more than 1 SD on the same side: a material's last four, or the last four of the parameter across materials | rejection |
| 10x | ten values in a row on the same side of the mean: a material's last ten, or the last ten across materials | rejection |

"More than" is strict: a value exactly 2 SD away doesn't fail 1-2s. Every rule is checked on every
run, not only after a 1-2s warning, so a slow drift that never crosses 2 SD still fails 4-1s or 10x.
The values before a run are those of its parameter in the test's earlier runs on the analyzer, by
when they were run, each as many SD from the mean as it was from its own target; the run's values
come last, in the order of their materials' levels.

**The rules for each test.** Every test uses all five rejection rules until a signatory or the
quality manager chooses fewer for it; at least one rejection rule stays. 1-2s always warns. Choosing
is clinical judgement, so it is theirs and audited.

**Violations and the gate.** A run that fails a rejection rule raises one violation for the test on
the analyzer, naming the rules. While one is open, no result of that test measured on that analyzer
is validated, alone or in a batch (`RESULTS_QC_GATE_CLOSED`), and the worklist and the test show
that QC holds them. A signatory or the quality manager resolves it by recording the corrective
action, once a later run of the test on the analyzer fails no rejection rule and ran every parameter
that failed, at the control level it failed at: the lab has fixed the fault and shown it fixed. A
run of the test's other parameters, or of another level, shows nothing about what failed. A value entered by hand records no analyzer, so the gate doesn't apply to
it; nor to a test without targets on the analyzer.

**Levey-Jennings charts.** For a parameter, analyzer and material, the staff web plots each run's
value over a period of up to 93 days, against the mean and 1, 2 and 3 SD of the target it was
compared with, with the rules each value failed, using Recharts (guide §9.2).

**Who.** The bench, the quality manager and the lab admin see QC; technologists, signatories and the
quality manager record runs; signatories and the quality manager set up materials, targets and
rules, and resolve violations. Every change is audited.

**Plans.** QC is in every LIS plan (plan §5.3) as `quality.qc`, added to each in a new version; the
privacy-only plan has no analyzers and no QC.

## Consequences

- Results can't be released from an analyzer whose QC failed until someone documents the fix, as
  ISO 15189 and the plan ask, and the reason shows where the technologist validates.
- The lab must set its targets from its own runs before a test is checked; until then QC is recorded
  but never closes the gate. The checks need no approval of ours: the rules are published ones, the
  numbers are the lab's.
- QC values read from analyzers' messages came with ADR-123.
- Still to come: QC for instruments without an
  interface, the QC due before the day's first patient sample, and external quality schemes.
