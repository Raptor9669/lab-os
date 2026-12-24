# ADR-073: Report amendments

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.6 and §22.17 (how an amendment is made and who hears of it).
  Builds on ADR-048 and ADR-050
- **Changed by:** ADR-141, under which an amendment can withdraw a test, be signed as an interim, and be called off;
  ADR-142, which lists everyone still to be told

## Context

Plan §3.5: "Amendments create a new version marked 'Amended', with the reason. The original is kept,
and everyone who received it is notified." NABL 112A and ISO 15189:2022 (7.4.1.6) want amended
reports kept as versions with the original. ADR-048 left a signed report deaf to its results until
amendments came; ADR-050 promised that an amended version reaches everyone who had the old one.

## Decision

**Starting.** A signatory (`reporting.report.amend`) reopens a signed report with a reason of up to
500 characters, naming the tests whose values were wrong. Results reopens them: each waits for
validation again with its values, and the bench replaces those that were wrong, with a reason, as
for any replaced value, and validates it again. A correction of the visit's details reopens no
test. Only a signed report not already being amended can be.

**While amended.** The report is a draft or ready again and follows its results like any other; the
queue marks it, and its signed version stands, unchanged. Nothing is sent to the patient until the
new version is signed (`REPORTING_REPORT_BEING_AMENDED`).

**Signing.** The next signing makes the next version. The amended report says, under its title,
which version it replaces and why (the general template's version 6). The version it replaces is
marked superseded; its verification page says so and leads to the current one (ADR-048). The
signed version keeps the reason.

**Who hears.** The new version goes on its own, by the same channel and number and in the same
language, to everyone an earlier version reached or was reaching, while the number is still on the
patient's record and they still agree to reports that way; and to the patient as any report does
when the lab sends reports on their own. It goes even if the lab doesn't send reports on their
own, since the plan has everyone told; holding for dues and sensitive tests withhold it as they
would any report. The message is its own (`reporting.report-amended`), saying the report was
corrected. A patient who opens an older link sees the current version, with a notice that it was
corrected and why.

**Audit.** `reporting.report.amendment-started` names the version replaced and how many tests were
reopened; `results.test-result.reopened` names who had validated the test. The reason stays with
the report and its new version: the audit trail holds IDs, never what was wrong.

## Consequences

- The original is kept and verifiable as superseded; the reason is printed on the version that
  corrects it.
- Each lab registers the new message template with WhatsApp and on DLT before go-live.
- The patient never reads a version known to be wrong from a link they hold.
- Releasing a report before signing back to the bench, and amending a report signed before
  amendments, need nothing more: both are ordinary reports by then.

## Alternatives considered

- **Reopening every test of the visit.** Validations that were right would be redone for nothing.
- **Letting results change after signing and redrafting on its own.** A signed report would change
  without a signatory deciding to amend it.
- **Opening the old version from an old link.** The patient could act on a result the lab knows is
  wrong.
