# ADR-085: LIS verification

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §22.15 (what `quality` owns in Phase 1, and its API), §22.14
  (`instruments` offers the values analyzers sent), §22.16 and §22.17 (`results` and `reporting`
  provide what verification compares). Builds on ADR-044, ADR-070, ADR-077 and ADR-083
- **Changed by:** ADR-147, which reads a printed value in the unit it is printed in

## Context

Plan §3.7 and §5, on ISO 15189:2022 and NABL 112A: at least every six months, the laboratory checks,
for at least 10 test types, that what the analyzer produced is what the LIS stored and what it
printed. Implementation guide §22.15 gives the report to `quality`.

The three values live in three modules. `instruments` keeps each analyzer result's exact text, as
the message carried it (REQ-INST-008). `results` keeps every revision of each value, the one from an
analyzer naming the instrument result it came from (ADR-044). `reporting` keeps the render model each
signed version printed (ADR-077). `results` and `reporting` already use `quality` (ADR-083,
ADR-084), so `quality` cannot call them without a cycle between modules.

## Decision

**A verification is a run, kept as it was found.** The quality manager or the lab admin starts a
verification for a site and a period of at most 366 days, by default the six months to today. The
run picks, for each test with values from an analyzer validated at the site in the period, up to
three test results spread across it: the first, the one in the middle and the last. It never picks
a sensitive test, whose values are for its signatories alone, or a test result made before results
recorded its test (ADR-070). For each value of each that came from an analyzer, it records, side by
side:
- the analyzer's value and units, as the message carried them;
- the value `results` stored from it, and the value it reported, with the unit;
- the value and unit the last signed version that holds the test printed, and that version.

A value matches when the stored value is the analyzer's text, less the spaces around it as results
stores it, and the printed value is the reported one. A value no longer the analyzer's (a manual
correction since) is left out, and a test result with none is not picked: it was not printed from
the analyzer. The printed value is found in the version's render model by the sample ID, the test's
name and the parameter's, as the page shows them; a version that printed the test without the value
is a mismatch. One not yet in a signed
version, or signed before the printed model was kept (ADR-077), is recorded as not printed. Each
run is kept whole, never changed.

**What a run concludes.** It has *passed* when at least 10 test types were compared and every value
matched; *failed* when any value didn't; and *too few tests* when fewer than 10 test types could be
compared. A person then reviews it, with a note, which a failed run must have: what was found and
what was done. The screen shows when the next verification is due: six months after the last run
reviewed as passed.

**Modules.** `quality` declares what it needs in its own API: `VerifiableResults`, the analyzer's
results to pick from and their stored values, which `results` provides; and `PrintedValues`, what
signed versions printed, which `reporting` provides. `instruments` offers `InstrumentValues`, each
instrument result's exact text. No module reads another's schema.

**Roles and plans.** The quality manager and the lab admin run and review verifications; signatories
see them. Each LIS plan gains `quality.lis-verification` in a new version.

## Consequences

- The six-monthly check NABL 112A asks for is one action, and its record shows each value side by
  side, so an assessor can follow it.
- A run picks results the same way every time, so two runs of the same period agree.
- Manual entries and calculated values aren't verified here: no analyzer produced them. Interface
  validation (REQ-INST-009) and the formula's approval (ADR-071) cover them.
- The comparison is of text: a printed value that formats the stored one differently counts as a
  mismatch, so the quality manager looks at it.
