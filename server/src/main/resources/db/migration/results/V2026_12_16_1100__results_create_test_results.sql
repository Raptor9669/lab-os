-- Results: each accepted test's result, a result for each parameter, and every value as a revision
-- that is never changed (implementation guide §22.16, ADR-044).

create schema results;
grant usage on schema results to labos_app;

alter default privileges for role labos_owner in schema results
  grant select, insert on tables to labos_app;

-- A test an accepted sample carries, at the version ordered, with the inputs of the ranges used.
create table results.test_result (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  order_item_id   uuid not null,
  specimen_id     uuid not null,
  visit_id        uuid not null,
  site_id         uuid not null,
  sample_id       text not null,
  test_version_id uuid not null,
  -- The patient's sex as the visit recorded it, and their age in days on the day of collection.
  patient_sex     text not null,
  age_days        integer not null,
  collected_at    timestamptz not null,
  accepted_at     timestamptz not null,
  status          text not null,
  validated_at    timestamptz,
  validated_by    uuid,
  created_at      timestamptz not null,
  version         integer not null,
  constraint test_result_tenant_id_key unique (tenant_id, id),
  constraint test_result_order_item_key unique (tenant_id, order_item_id),
  constraint test_result_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint test_result_patient_sex_check check (patient_sex in ('female', 'male', 'other')),
  constraint test_result_age_days_check check (age_days >= 0),
  constraint test_result_status_check check (status in ('in-process', 'to-validate', 'validated')),
  constraint test_result_validation check (
    (status = 'validated') = (validated_at is not null) and (validated_at is null) = (validated_by is null)
  ),
  constraint test_result_version_check check (version > 0)
);

select platform.enable_tenant_isolation('results.test_result');
grant update (status, validated_at, validated_by, version) on results.test_result to labos_app;

create index test_result_worklist_idx on results.test_result (tenant_id, status, accepted_at, id);
create index test_result_specimen_idx on results.test_result (tenant_id, specimen_id);

-- A parameter of a test result; [revision] is its current revision, 0 before it has a value.
create table results.result (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  test_result_id uuid not null,
  parameter_code text not null,
  position       integer not null,
  revision       integer not null,
  constraint result_tenant_id_key unique (tenant_id, id),
  constraint result_parameter_key unique (tenant_id, test_result_id, parameter_code),
  constraint result_test_result_fk foreign key (tenant_id, test_result_id) references results.test_result (tenant_id, id),
  constraint result_revision_check check (revision >= 0)
);

select platform.enable_tenant_isolation('results.result');
grant update (revision) on results.result to labos_app;

-- Every value a result has had. Never updated or deleted (REQ-RSLT-002).
create table results.result_revision (
  tenant_id            uuid not null references platform.tenant (id),
  result_id            uuid not null,
  number               integer not null,
  value                text not null,
  reported_value       text not null,
  unit                 text,
  flag                 text,
  range_low            numeric,
  range_high           numeric,
  source               text not null,
  instrument_result_id uuid,
  analyzer_id          uuid,
  analyzer_units       text,
  analyzer_flags       text,
  reason               text,
  recorded_at          timestamptz not null,
  recorded_by          uuid,
  constraint result_revision_pkey primary key (result_id, number),
  constraint result_revision_result_fk foreign key (tenant_id, result_id) references results.result (tenant_id, id),
  constraint result_revision_number_check check (number > 0),
  constraint result_revision_value_check check (length(value) between 1 and 200 and length(reported_value) between 1 and 200),
  constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'no-range', 'not-numeric', 'unit-mismatch')
  ),
  constraint result_revision_flagged check ((unit is null) = (flag is null)),
  constraint result_revision_source_check check (source in ('analyzer', 'manual')),
  constraint result_revision_analyzer check (
    (source = 'analyzer') = (instrument_result_id is not null and analyzer_id is not null and analyzer_units is not null
      and analyzer_flags is not null)
  ),
  constraint result_revision_entered check (source <> 'manual' or recorded_by is not null),
  constraint result_revision_reason check ((number = 1) = (reason is null)),
  constraint result_revision_reason_length check (length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('results.result_revision');

create unique index result_revision_instrument_result_key on results.result_revision (tenant_id, instrument_result_id)
  where instrument_result_id is not null;
