# ADR-126: What follows a QC failure

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-083, implementation guide §22.15. Requirements REQ-QUAL-015, REQ-QUAL-016
- **Changed by:** ADR-145, which prints remarks on a sample

## Context

ADR-083 holds a test once its QC fails, and lets it go once a later run passes and the corrective action is
recorded. Two things were missing:

- A fault found at 11:00 may have been there since the last good run at 08:00. ISO 15189:2022 §7.3.7.2 asks the
  lab to evaluate the patients' results from in between. Nothing listed them.
- The 4-1s and 10x rules look at earlier runs, whatever happened since. After a calibration they went on failing
  on values from before it.

## Decision

1. **The corrective action comes first.** It is recorded once, while the violation is open. If it didn't work, the
   next run fails and raises a violation of its own. The hold is still lifted only by resolving the violation
   after a run that passes.
2. **The person recording it says whether it changed the measurement,** as a calibration, a repair or a new
   reagent lot does. Only then do 2-2s, 4-1s and 10x count from that moment. The default is no: running the
   control again must not hide a shift that is still there.
3. **The results at risk are listed.** They are the results whose failing parameters the analyzer measured after
   the last run that passed *and* ran what failed, at the same levels. The list ends at the run that resolves the
   violation. With no good run known, it goes back 31 days.
4. **The list carries no values.** It links to each result, where the usual permissions apply. A result measured
   again elsewhere, or typed over, is no longer the analyzer's, so it leaves the list.
5. **If any was validated, resolving needs what the review found.** Lab OS doesn't decide whether a result was
   wrong: the lab repeats what it chooses, and amends reports as usual (ADR-073).

## Consequences

- Nothing is recalled or amended by itself.
- Held results can be validated once the violation is resolved. The screen says to run those samples again first.
- **For the quality manager and a pathologist to approve:** counting afresh after a stated change, and the 31 days.

## Alternatives considered

- **Counting afresh after every rejected run or every corrective action.** Rejected: a plain rerun would then pass
  a shift that is still there.
- **Holding or recalling the released results automatically.** Rejected: most are usually right, and whether to
  amend is clinical judgement.
