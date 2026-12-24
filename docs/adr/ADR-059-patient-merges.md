# ADR-059: Patient merges

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.7 (what `merge_record` holds, and `Patients.records`),
  §22.11 and §22.12 (visits and money read a person's records together). Builds on ADR-036
  (matching)
- **Changed by:** ADR-103, which refuses a merge of two records that differ in sex or birth date; ADR-144, which
  compares only values that could be measured

## Context

Guide §22.7 has the desk see likely matches while registering, and nothing merged
automatically. A supervisor approves merges and can undo them, and both are audited. Every merge
must be undoable.

Visits, bills, advances, payments, samples and reports each name the patient record they were
made for. Rewriting those records to point at the record kept would make undoing a merge a second
rewrite of every module's records, guessing which rows were whose.

## Decision

**A merge joins a duplicate into the record kept.** The lab admin (`identity.patient.merge`)
merges one record into another with a reason, after seeing both side by side. The merged record
is never deleted or changed beyond being marked merged into the one kept. A merge is refused when
the two are the same record, either is already merged, or the duplicate has records merged into
it. Chains never form, so undoing one merge never touches another.

**Nothing else is rewritten.** Every record of the other modules keeps the patient it was made
for: a visit keeps its copy of who the patient was then, and a bill or receipt its patient. They
read a person's records through `Patients.records(patient)`: the record kept and every one merged
into it.

- The kept record's visits are its own and those of every record merged into it.
- Its dues and advances are those of all its records. An advance taken on either pays the bills of
  either, and the cash limit of plan §4.5 counts the cash from all of them on the day. Payments for
  the person take one lock, the kept record's.
- A merged record takes no new visit or advance: the desk works on the kept one.
- Consent stays with the record it was captured on. A withdrawal counts for the person: a record's
  consent to a purpose doesn't hold once another record of the same person has withdrawn that
  purpose after it was given, so nothing is sent on an old consent to someone who has since said
  no. The patient's consents, at the desk and on their privacy page, show that purpose as withdrawn,
  and the desk is told it was on another of their records. Asking again on the record kept gives a
  consent later than the withdrawal, which holds.

**Finding.** Search by name or mobile number, and the duplicate warning, leave merged records
out. Search by patient ID still finds one, and shows the record it was merged into, so an old slip
leads to the right record.

**Undo.** The lab admin undoes a merge with a reason. The merged record is its own again, with
everything that was made for it. A payment made while they were merged stays as it was made.

**Reports a merge touched.** A report signed while two records were merged may show earlier results
of the one that an undone merge takes back. After a merge or an undo, reporting checks the signed
reports of both records and lists each one that shows an earlier result which is no longer the
patient's, for a signatory to amend or to keep as signed with a reason (REQ-REPT-033, ADR-103).

**Audit and events.** `identity.patient.merged` and `identity.patient.unmerged`, on the merge.
`PatientsMerged` and `PatientsUnmerged` carry the two records' IDs only.

## Consequences

- Undoing a merge is exact: nothing but the mark on the duplicate and the merge record changes.
- Every module that lists a person's history asks identity for the person's records first.
  Cumulative reports (September) will do the same.
- Two records stay in the database for one person. That's the price of an exact undo.

## Alternatives considered

- **Rewriting every module's patient references.** Rejected: undoing it needs a record of every row
  changed, in every module, and breaks module ownership of tables.
- **A request by the desk and approval by a supervisor.** Not now: the supervisor merges after
  seeing both records, which is the approval. A request queue can come later without changing
  what a merge is.
