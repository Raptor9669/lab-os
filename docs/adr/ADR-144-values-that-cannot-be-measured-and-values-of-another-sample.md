# ADR-144: Values that can't be measured, values of another sample, and what analyzers call things

- **Status:** Proposed. A pathologist approves the wording in point 1
- **Date:** 2026-12-23
- **Changes:** ADR-099 (a parameter with a unit takes a number, or why there is none), ADR-043 (one code may serve several tests; the
  order cache drops cancelled work), ADR-092 (values can return to the unmatched queue), ADR-127 (a mapping may approve spellings of
  the unit); implementation guide §22.14 and §22.16. Requirements REQ-RSLT-032, REQ-RSLT-033, REQ-INST-018 to REQ-INST-020

## Context

Four things stopped the bench (`operations-audit.md`, O13, O14, O16 and section C):

- A blood count with clumped platelets couldn't be validated: every parameter needs a value, and one with a unit takes only a number.
- Values attached to the wrong patient's sample, as when two tubes are swapped, could be neither withdrawn nor moved.
- An analyzer's unit had to match the lab's letter for letter, so `m[IU]/L` wasn't `mIU/L`, and one code served one test, so glucose
  fasting and after a meal couldn't both be mapped.
- Analyzers were still asked for tests that had been cancelled, and for rejected samples.

## Decision

1. **A parameter that can't be measured says why**, from a list: platelets clumped, sample haemolysed, lipaemic, icteric, clotted or
   insufficient, an interfering substance, or no reading from the analyzer. The report prints it in the value's place, as "Not
   measurable: sample clotted". It is compared with nothing, and a parameter calculated from it isn't calculated. The test is validated
   on its own. Free-text and calculated parameters don't take it.
2. **The bench withdraws a test's values with a reason**, before it is validated, because they are another sample's. All of them go,
   since they came from one tube. They stay in the history, marked, and the test waits for its own. Those an analyzer sent return to
   the unmatched queue, where staff give each to its sample; they never attach by themselves. A critical alert nobody had called closes;
   if someone was told, a call back is owed (ADR-104).
3. **A mapping may list up to five spellings of the parameter's unit.** They say that the analyzer means the same unit, never that a
   value is converted. The signatory approves them with the code. Quality control reads them the same way.
4. **One code may be mapped to several tests.** The result is of the one the tube was taken for. When the tube has more than one, it is
   marked as matching two tests, and the bench enters it by hand. The tests share the analyzer's quality control: a failure of one holds
   them all.
5. **Work that is dropped leaves the order cache.** A cancelled test or a rejected sample is taken out of each analyzer's entry. A value
   the analyzer sends all the same is still matched and kept.

## Consequences

- Withdrawing uses the permission to record results, and is audited as `results.test-result.values-withdrawn` with
  `instruments.result.taken-back` for each value sent back.
- A validated test is sent back first (ADR-101), or amended once signed (ADR-073).
- An existing mapping has no spellings. To add one, draft the code again, retire the old mapping and approve the new one.
