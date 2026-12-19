-- Migrated results (ADR-093): the lab's earlier results, imported from its old LIS as CSV, each a
-- parameter's value as the old system gave it. They are never changed, and nothing reports, signs
-- or sends them; delta checks and the report's earlier results read them.
create table results.history_import (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  rows        integer not null,
  added       integer not null,
  known       integer not null,
  imported_at timestamptz not null,
  imported_by uuid not null,
  constraint history_import_tenant_id_key unique (tenant_id, id),
  constraint history_import_counts check (rows between 1 and 20000 and added >= 0 and known >= 0 and added + known = rows)
);
select platform.enable_tenant_isolation('results.history_import');

create index history_import_latest_idx on results.history_import (tenant_id, imported_at desc);

create table results.migrated_result (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  import_id        uuid not null,
  patient_id       uuid not null,
  test_id          uuid not null,
  parameter_code   text not null,
  source_reference text not null,
  collected_at     timestamptz not null,
  reported_value   text not null,
  unit             text,
  flag             text,
  range_low        numeric,
  range_high       numeric,
  constraint migrated_result_import_fk foreign key (tenant_id, import_id) references results.history_import (tenant_id, id),
  constraint migrated_result_once unique (tenant_id, source_reference, test_id, parameter_code),
  constraint migrated_result_source_reference_check check (source_reference ~ '^[A-Za-z0-9/._-]{1,40}$'),
  constraint migrated_result_value_check check (length(reported_value) between 1 and 100),
  constraint migrated_result_flag_check
    check (flag is null or flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'abnormal')),
  constraint migrated_result_range check (
    (unit is not null or (range_low is null and range_high is null))
    and (range_low is null or range_high is null or range_low <= range_high)
  ),
  constraint migrated_result_collected check (collected_at >= timestamptz '2000-01-01 00:00+05:30')
);
select platform.enable_tenant_isolation('results.migrated_result');

-- A patient's migrated values of a test, latest first, as delta checks and the report read them.
create index migrated_result_patient_test_idx on results.migrated_result (tenant_id, patient_id, test_id, collected_at desc);

-- A delta check says when the last value it compared with was a migrated one.
alter table results.result_revision add column delta_previous_migrated boolean;
update results.result_revision set delta_previous_migrated = false where delta_failed is not null;
alter table results.result_revision
  add constraint result_revision_delta_migrated check ((delta_failed is null) = (delta_previous_migrated is null));
