# ADR-101: Sending a validated test back to the bench before its report is signed

- **Status:** Proposed. It changes when a validated result can change, so it needs a pathologist's
  approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changes:** implementation guide §22.16 (a reopened test keeps why) and §22.17 (reporting sends
  a test back before signing). Builds on ADR-044, ADR-073 and ADR-076

## Context

A validated test takes no more values (REQ-RSLT-005). The only way back to the bench was to amend
a signed report (ADR-073). A signatory who saw a wrong value while reviewing a report, or a
technologist who saw their own slip after validating, had to let the wrong report be signed, and
perhaps sent, before it could be corrected. And when a test did come back for an amendment, the
bench wasn't shown why.

## Decision

**Before signing, a test goes back with a reason.** Staff who validate results or sign reports
(`reporting.report.return-tests`: technologists and signatories) send one or more validated tests
of a report back to the bench, with a reason of up to 500 characters. Each waits for validation
again with its values kept; a value is then replaced with a reason, as any value is, and the test
validated again.

**Only while nothing signed carries them.** The report is a draft or ready, with no signed version
in force, or is already being amended. A signed report, or one following a signed interim
(ADR-076), is amended instead, so that its next version says it replaces one.

**In one transaction, in reporting.** The report is locked, the tests reopened through results,
and the report's progress counted again, so a report that was ready is a draft at once and a
signing under way for it fails as a report changed since it was prepared. The use case is
idempotent and audited (`reporting.report.tests-returned`).

**The bench sees why.** Results keeps each reopening with its reason, who asked and when, and who
had validated the test, for an amendment's tests as well. The test's screen shows the latest
while the test waits.

## Consequences

- A known-wrong value no longer has to be signed to be corrected.
- A test sent back and validated again is counted as validated once: turnaround time runs to the
  last validation.
- The reason isn't printed: nothing signed carried the earlier value.

## Alternatives considered

- **Undoing validation from the test's screen, in results.** The report would learn of it from an
  event, a moment later, and could be signed in between with the test still counted as validated.
- **Amending for every correction.** A patient would receive a report known to be wrong.
