# ADR-151: Smaller corrections: marked copies, quiet hours, names, and what stays as it is

- **Status:** Proposed. Counsel decides point 5.
- **Date:** 2026-12-23
- **Changes:** ADR-050 (when a report goes out), ADR-077 (copies), ADR-086 (what MIS counts)

## Context

The operations audit of 23 December 2026 listed small gaps in daily work, and one privacy question.

## Decision

1. **A replaced or voided version prints from a marked copy**, which says REPLACED or VOID across every page. The signed
   file can't be marked without breaking its signature, so it stays as it is, offered as the signed original.
2. **A lab may set quiet hours.** A routine visit's report that would go out on its own in them waits for their end. An urgent
   visit's report never waits, nor does anything a member of staff sends, a one-time code or a critical-value alert. No lab
   has quiet hours until its admin sets them, because holding a result is a choice the lab makes.
3. **The lab admin corrects a staff member's name, not their email.** The email is how they sign in to every lab they work for,
   so an admin who could change it could take over the account elsewhere. A wrong address is put right by adding the
   person again and deactivating the first account.
4. **MIS leaves out a visit whose every test was cancelled**, from registrations and patient turnaround. The money taken and
   refunded for it still counts.
5. **One sensitive test still keeps the whole report from going out on its own.** Sending the rest without it would tell whoever
   reads the phone that something was left out. The desk sees the report in its list of reports to give, and gives it in person
   or sends it when the patient asks.

## Consequences

- A version signed before the models were kept has no marked copy; only the signed original opens.
- A report waiting for the end of quiet hours shows as queued. If it is amended meanwhile, the patient gets both messages, and the
  first link shows the version in force.
