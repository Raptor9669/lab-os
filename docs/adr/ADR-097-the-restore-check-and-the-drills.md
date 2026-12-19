# ADR-097: The restore check and the drills

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §15.4 (rehearsal), REQ-OPS-004 to REQ-OPS-006,
  `docs/runbooks/restore-drill.md`, `docs/runbooks/downtime-drill.md`. Builds on ADR-009 (backups),
  ADR-092 (the downtime kit) and ADR-096 (the load tests)

## Context

Phase 1 can't end until a downtime drill and a restore drill have passed (plan §9.4): the internet
cut for a full shift with the work back-entered cleanly, and a restore that meets the recovery
point and time objectives of plan §6.6, at most 5 minutes of data lost and 4 hours to recover.
Plan §12.4 repeats both every quarter.

A drill is people and infrastructure: an RDS restore, a cut cable, a desk working on paper. What
the code can give it is a way to tell, without judgement, that what came back is whole, and how
recent it is. A restore that looks fine can still be wrong: a snapshot older than thought, a
database restored without its policies or by the wrong role, rows changed since the anchors were
written.

## Decision

**A restore check, in the server image.** `com.labos.RestoreCheck` starts the application with the
server's own configuration, but in a `restore-check` profile with no web server, no scheduled jobs
and no republication of events, so that checking a restored copy sends no message and changes no
row. It checks, and prints a report on standard output:

- **every tenant's audit chain verifies**, from the first event to the chain head, and against the
  daily anchors kept in write-once storage (guide §6.6). The anchors are not in the database, so no
  restore brings back an older or altered copy of them: a database that disagrees with them was
  changed, or isn't the one that was backed up;
- **no tenant table lost its isolation**: every table with a `tenant_id` has row-level security
  and its `tenant_isolation` policy, and the application's role owns no table, as the coverage
  test requires of every build (guide §6.3);
- **the recovery point**: the newest audit event in any tenant. Every change of note writes one,
  so it is the moment the restored data reaches. Given when the drill's failure was declared,
  `--labos.platform.restore-check.failed-at`, it reports the data lost, and fails beyond the limit,
  5 minutes unless told otherwise.

It exits 0 when everything passed, so a drill's script can stop on a failure. The report holds IDs,
counts, times and table names only, and is kept with the drill's record. The check records no audit
event: the database it checks is the evidence. Locally, `./gradlew :server:checkLocalRestore` runs
it against the database from `./dev up`.

**The drills are runbooks.** `docs/runbooks/restore-drill.md` restores staging to a point in time
under load from the morning-peak simulation (ADR-096), runs the check, and records the data lost and
the time taken. `docs/runbooks/downtime-drill.md` takes the pilot lab through a shift on paper with
the downtime kit (ADR-092): Lab Connect buffering the analyzers, the paper form and the downtime
labels, then back-entry, the unmatched results attaching and the lab admin's review. Each says what
to record, and the validation pack's go-live checklist asks for both records (ADR-095).

## Consequences

- A restore is checked the same way every time, by the code the server runs, not by eye.
- The data lost is measured from evidence every tenant writes anyway, with nothing added for the
  drill.
- The restored copy stays as it was restored: the check starts nothing that acts on its own.
- Recovery time stays a stopwatch measurement in the runbook: the check only says when the data is
  fit to serve.
- The drills themselves remain real-world work: staging infrastructure for the restore, the pilot's
  staff and printers for the downtime drill.
