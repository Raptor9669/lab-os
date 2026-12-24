-- The retention engine's records (ADR-115, plan §4.7): the lab's legal holds, and what each nightly
-- run found past its period. Neither is ever deleted.

-- A hold keeps every record of one patient, or every record of one entry of the retention schedule,
-- until it is released.
create table platform.legal_hold (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  -- The patient whose records are held, in the identity module. No foreign key crosses modules.
  patient_id     uuid,
  -- Or the retention schedule's entry, such as `reports`.
  schedule_key   text,
  reason         text not null,
  -- The case, notice or order the hold is for, when it has a number.
  reference      text,
  placed_at      timestamptz not null,
  placed_by      uuid not null,
  released_at    timestamptz,
  released_by    uuid,
  release_reason text,
  constraint legal_hold_on_one_thing check (num_nonnulls(patient_id, schedule_key) = 1),
  constraint legal_hold_schedule_key_format check (schedule_key ~ '^[a-z][a-z0-9-]{0,63}$'),
  constraint legal_hold_reason_length check (length(reason) between 1 and 500),
  constraint legal_hold_reference_length check (length(reference) between 1 and 100),
  constraint legal_hold_release_reason_length check (length(release_reason) between 1 and 500),
  constraint legal_hold_released_whole check (num_nulls(released_at, released_by, release_reason) in (0, 3)),
  constraint legal_hold_released_after check (released_at >= placed_at)
);

create index legal_hold_listed on platform.legal_hold (tenant_id, placed_at desc);
create index legal_hold_open_patient on platform.legal_hold (tenant_id, patient_id) where released_at is null;

-- One run of the engine for the lab.
create table platform.retention_run (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  started_at  timestamptz not null,
  finished_at timestamptz not null,
  -- Whether the deployment let the run delete anything.
  deleting    boolean not null,
  constraint retention_run_tenant_id_key unique (tenant_id, id),
  constraint retention_run_finished_after check (finished_at >= started_at)
);

create index retention_run_latest on platform.retention_run (tenant_id, started_at desc);

-- What the run found of one kind of record. Counts only: a deleted record leaves no other trace here.
create table platform.retention_run_kind (
  tenant_id    uuid not null references platform.tenant (id),
  run_id       uuid not null,
  record_kind  text not null,
  schedule_key text not null,
  -- Whether the schedule's period was confirmed when the run was made.
  confirmed    boolean not null,
  past_period  integer not null,
  held         integer not null,
  deleted      integer not null,
  primary key (tenant_id, run_id, record_kind),
  constraint retention_run_kind_run_fk foreign key (tenant_id, run_id) references platform.retention_run (tenant_id, id),
  constraint retention_run_kind_counts check (held >= 0 and deleted >= 0 and held + deleted <= past_period),
  constraint retention_run_kind_deleted_only_confirmed check (deleted = 0 or confirmed)
);

select platform.enable_tenant_isolation('platform.legal_hold');
select platform.enable_tenant_isolation('platform.retention_run');
select platform.enable_tenant_isolation('platform.retention_run_kind');

-- A hold changes only by being released, and a run never changes.
revoke update on platform.legal_hold, platform.retention_run, platform.retention_run_kind from labos_app;
grant update (released_at, released_by, release_reason) on platform.legal_hold to labos_app;

-- The role that deletes sees one lab at a time, as the application does.
grant usage on schema platform to labos_retention;
grant execute on function platform.current_tenant_id() to labos_retention;
