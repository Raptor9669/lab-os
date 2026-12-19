# Runbook: the restore drill

Status: draft for the Phase 1 exit (plan §9.4), then every quarter (plan §12.4). It proves that a
restore meets plan §6.6: **at most 5 minutes of data lost, and serving again within 4 hours**
(ADR-009, guide §15.4, ADR-097).

Run it on staging, never on production. It takes about half a day, with two people: one runs the
restore, one keeps the record.

## Before you start

- Staging runs the release that production runs, with point-in-time recovery on its database.
- Staff sign-ins for the load: run the end-to-end tests' sign-in setup against staging, so
  `web/e2e/.auth` holds its sessions (ADR-096).
- The record: a copy of the table at the end of this runbook, and somewhere to keep the restore
  check's report.
- Tell the team: staging will be unavailable for the drill.

## 1. Put load on staging

Start the morning peak against staging and leave it running, so data is being written when the
failure comes:

```
LABOS_PERF_BASE_URL=https://<staging> LABOS_PERF_VISITS_PER_SECOND=1 LABOS_PERF_MINUTES=60 \
  ./gradlew :tools:performance:gatlingRun --simulation com.labos.performance.MorningPeak
```

## 2. Declare the failure

After at least 10 minutes of load, note the time in UTC to the second: this is **the failure**.
Record it. From this moment, treat staging's database as lost.

Stop the load test.

## 3. Restore

Start the stopwatch: recovery time runs from the failure.

1. Stop the staging server's ECS service (desired count 0), so nothing writes to the old database.
2. In RDS, restore the staging database to its latest restorable time, as a new instance, with the
   same parameter group, subnet group and security groups.
3. Point staging's database endpoint at the new instance (its Secrets Manager entry or its DNS
   name, as staging is set up).
4. Run the migrations, as every release does: they verify their checksums and apply nothing.

## 4. Check what came back

Run the restore check from the server image, as a one-off ECS task with the server's own task
definition and the failure's time:

```
java -cp labos-server.jar com.labos.RestoreCheck --labos.platform.restore-check.failed-at=<the failure, e.g. 2027-03-01T05:30:00Z>
```

It starts nothing that sends or changes anything, prints its report, and exits 0 only if:

- every lab's audit chain verifies, against the anchors in write-once storage;
- no tenant table lost row-level security, and the application's role owns no table;
- the data lost, from the newest restored event to the failure, is within 5 minutes.

Keep the report. If it fails, stop: the drill failed. Record what it says and open an incident.

## 5. Serve again

1. Start the staging server's ECS service again.
2. Sign in to the staff web as a lab admin of the demo lab, open a patient registered during the
   load, and check their visit and bill.
3. Stop the stopwatch when that works: this is **the recovery time**.

## 6. Record

| | |
|---|---|
| Date, and who ran it | |
| Release | |
| The failure (UTC) | |
| The recovery point, from the report | |
| Data lost, from the report (limit 5 minutes) | |
| Recovery time (limit 4 hours) | |
| Restore check passed | yes / no |
| What went wrong, and what we changed | |

Sign it and keep it with the restore check's report. The validation pack's go-live checklist asks
for it (ADR-095).

## 7. Clean up

Delete the old staging instance once the restored one has served for a day.
