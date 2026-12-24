# ADR-145: Missing quality control, remarks on samples, and corrected ranges

- **Status:** Proposed. The quality manager confirms the default in point 1, and a pathologist points 3, 6 and 7
- **Date:** 2026-12-23
- **Changes:** ADR-083 (the QC gate also looks for QC that is missing); ADR-063 (a sample may be rejected before
  receipt, as lost or broken), ADR-065 (aliquots share remarks), ADR-037 (earlier
  results may be read against a later version's ranges), ADR-103 (a report may be outdated by a range); implementation guide §22.13 and §22.18. The general template is at
  version 16. Requirements REQ-QUAL-017, REQ-SPEC-022 to
  REQ-SPEC-024, REQ-RSLT-034 and REQ-RSLT-035

## Context

The QC gate held results only while a failed run was open (`operations-audit.md`, O17). A lab that ran no QC that day, never set any
up, or let its control lot expire was told nothing.

Samples lost facts too (O18). A poor sample was accepted without a word to whoever validated it. A tube broken on its way could be
rejected only after a false receipt. Rejecting a mislabelled tube said nothing of the aliquots poured from it.

A reference range approved wrongly could be corrected only for visits registered afterwards (O19). A test keeps the version it was
ordered at, so open tests went on being flagged by the wrong range, and nothing said which reports it had touched.

## Decision

1. **A result needs a QC run that passed in the hours before it was measured.** The lab chooses what happens without one: nothing, a
   warning, or the result waits. It chooses the hours too, from 1 to 168. Until someone chooses, the bench is warned, over 24 hours.
2. **A run that failed no rejection rule counts**, also one made after the result: it says as much of it. Values entered by hand name no
   analyzer, so none of this applies to them.
3. **A poor sample may be accepted with remarks**: haemolysed, lipaemic, icteric, less than required, or past its stability limit. Its
   tests show them, are looked at one by one and never validated in a batch, and the report prints them under the sample. Aliquots carry
   them. They are part of the acceptance, so they never change.
4. **A collected sample that never reached the lab is rejected as lost or broken**, without a receipt, and recollected like any other.
   It is the only reason a sample can have before receipt.
5. **Rejecting a sample names its aliquots, and leaves them as they are.** A fault of the tube, such as too little left in it, isn't
   theirs; a wrong label is. The bench decides, and rejects each one it must.
6. **A corrected range is a new version of the test, approved as always, and the lab then sees which earlier results it changes.** The
   list compares each result with the active version's ranges, for as far back as three years. It compares only when the new version
   has the same method, units, decimals, answers and formulas: otherwise its ranges are for another measurement.
7. **A signatory approves which results are read again, with a reason.** An open test is read again at once, and new values go by the
   corrected range. A validated test is never changed: its report can't be signed until the test goes back to the bench, which reads it
   again. A signed report is listed as outdated, for a signatory to amend or keep (REQ-REPT-033). The test keeps the version it was
   measured by, and records whose ranges it goes by.

## Consequences

- Signatories and the quality manager choose, with the permission to set up QC; the change is audited as `quality.qc-requirement.set`.
- A test validated without QC says so in its audit entry (`qcMissing`), so a lab that only warns can find them.
- A fault seen only after acceptance isn't a remark: the bench rejects the sample, or enters the parameters as not measurable (ADR-144).
- The rejection rate counts samples received, so one lost before receipt is in the list to recollect but not in the rate.
- A value that becomes critical by a corrected range opens an alert when it is read again: at once in an open test, and once sent back
  in a validated one. The signatory sees it in the list first.
- A lab that starts to hold results holds those already waiting as well.
