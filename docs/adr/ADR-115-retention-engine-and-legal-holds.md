# ADR-115: The retention engine and legal holds

- **Status:** Proposed. Deletion stays off until counsel confirms the periods (plan §4.7)
- **Date:** 2026-12-22
- **Changes:** ADR-033 and ADR-058, which left deletion to this engine; implementation guide §6.1, §6.2
  and §22.3. Requirements REQ-PLAT-026 and REQ-PLAT-027

## Context

Plan §4.7: "The retention engine applies these per record type and per tenant, supports legal holds, and
deletes or anonymises records when their period ends." The schedule existed, but nothing applied it, and
its periods aren't confirmed yet.

## Decision

1. **The platform decides when, and each module knows how.** A module declares a `RetentionSource` for
   each kind of record: which are past a date, and how to delete one with all its parts. The engine runs
   every night at 03:00 for each lab, in batches, each its own transaction.
2. **Two switches guard deletion.** `labos.platform.retention.delete` must be on, and the schedule's entry
   must be `confirmed`. Both are off today, so a run only counts. The lab admin sees the counts.
3. **A role of its own deletes.** `labos_retention` can't sign in, and is the only role with DELETE on
   these tables. `labos_app` may switch to it but doesn't inherit it, so an ordinary query still can't
   delete. Row-level security applies to it.
4. **A legal hold is on a person or on a kind of record.** A hold on a patient covers the records merged
   with theirs (ADR-059). Placing a hold and deleting a batch take the same lock, so nothing a hold covers
   goes once it is placed.
5. **Evidence outlives the report it is behind.** Results and prescriptions wait until their visit has no
   report. This replaces ADR-058's idea of lengthening a prescription's lock.
6. **Bills count from the end of their financial year.** Eight years from then also passes the GST period.
   A bill an advance paid is kept, since an advance's balance is counted from the payments made from it.
7. **Files go before the transaction commits.** If it then fails, the next run finds the record and
   deletes both. The other order could leave a file that nothing names.

## Consequences

- An older database needs the new role before it migrates: `./dev up` adds it, and production's
  infrastructure code must create it.
- Not deleted yet: patients, visits, samples, consent records, QC records, bills an advance paid, and the
  audit chain. A visit's and a patient's own records can go only when nothing about them is left, which
  needs its own decision. The screen shows no counts for these.
- The audit trail names a deleted record by kind and ID only.

## Alternatives considered

- **Granting DELETE to the application.** Rejected: any mistaken query could then delete a record.
- **Deleting by following foreign keys.** Rejected: a new table would be deleted from without anyone
  deciding that it should be.
