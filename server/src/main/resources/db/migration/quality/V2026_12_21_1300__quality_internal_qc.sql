-- The quality schema: internal quality control and the QC gate (REQ-QUAL-001 to REQ-QUAL-006,
-- ADR-083, guide §22.15). Analyzers are instruments', and tests catalog's, so they have no foreign
-- keys here.

create schema quality;
grant usage on schema quality to labos_app;

-- Read and insert only, unless a table grants more below: nothing here is ever deleted.
alter default privileges for role labos_owner in schema quality
  grant select, insert on tables to labos_app;

-- A control material: the lab's name for it, its lot, its level and its expiry. Retired, never
-- deleted, once its lot is finished.
create table quality.qc_material (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  name        text not null,
  lot         text not null,
  level       smallint not null,
  expires_on  date not null,
  created_at  timestamptz not null,
  created_by  uuid not null,
  retired_at  timestamptz,
  retired_by  uuid,
  version     integer not null,
  constraint qc_material_tenant_id_key unique (tenant_id, id),
  constraint qc_material_key unique (tenant_id, name, lot, level),
  constraint qc_material_name_check check (length(name) between 1 and 100),
  constraint qc_material_lot_check check (length(lot) between 1 and 40),
  constraint qc_material_level_check check (level between 1 and 6),
  constraint qc_material_retired check ((retired_at is null) = (retired_by is null)),
  constraint qc_material_version_check check (version > 0)
);

select platform.enable_tenant_isolation('quality.qc_material');
grant update (retired_at, retired_by, version) on quality.qc_material to labos_app;

-- The lab's own mean and SD for one parameter of a test on an analyzer with a material, in the
-- parameter's unit. Setting another replaces it, which keeps it for the values compared with it.
create table quality.qc_target (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  analyzer_id    uuid not null,
  test_id        uuid not null,
  parameter_code text not null,
  material_id    uuid not null,
  mean           numeric not null,
  sd             numeric not null,
  unit           text not null,
  source         text not null,
  set_at         timestamptz not null,
  set_by         uuid not null,
  replaced_at    timestamptz,
  constraint qc_target_tenant_id_key unique (tenant_id, id),
  constraint qc_target_material_fk foreign key (tenant_id, material_id) references quality.qc_material (tenant_id, id),
  constraint qc_target_parameter_check check (length(parameter_code) between 1 and 20),
  constraint qc_target_sd_check check (sd > 0),
  constraint qc_target_unit_check check (length(unit) between 1 and 40),
  constraint qc_target_source_check check (length(source) between 1 and 500),
  constraint qc_target_replaced check (replaced_at is null or replaced_at >= set_at)
);

select platform.enable_tenant_isolation('quality.qc_target');
grant update (replaced_at) on quality.qc_target to labos_app;

create unique index qc_target_current_key on quality.qc_target (tenant_id, analyzer_id, test_id, parameter_code, material_id)
  where replaced_at is null;

-- The rejection rules a test uses; a test without a row uses all five (REQ-QUAL-004).
create table quality.qc_rule_set (
  tenant_id  uuid not null references platform.tenant (id),
  test_id    uuid not null,
  rules      text[] not null,
  updated_at timestamptz not null,
  updated_by uuid not null,
  version    integer not null,
  constraint qc_rule_set_pkey primary key (tenant_id, test_id),
  constraint qc_rule_set_rules_check check (
    cardinality(rules) between 1 and 5 and rules <@ array['1-3s', '2-2s', 'R-4s', '4-1s', '10x']::text[]
  ),
  constraint qc_rule_set_version_check check (version > 0)
);

select platform.enable_tenant_isolation('quality.qc_rule_set');
grant update (rules, updated_at, updated_by, version) on quality.qc_rule_set to labos_app;

-- A QC run of a test on an analyzer, and what the rules made of it. Never changed.
create table quality.qc_run (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  analyzer_id  uuid not null,
  test_id      uuid not null,
  run_at       timestamptz not null,
  status       text not null,
  recorded_at  timestamptz not null,
  recorded_by  uuid not null,
  constraint qc_run_tenant_id_key unique (tenant_id, id),
  constraint qc_run_status_check check (status in ('accepted', 'warning', 'rejected'))
);

select platform.enable_tenant_isolation('quality.qc_run');

create index qc_run_subject_idx on quality.qc_run (tenant_id, analyzer_id, test_id, run_at, recorded_at);

-- Each value of a run: the target it was compared with, how many SD from its mean it was, and the
-- rules it failed. Never changed.
create table quality.qc_result (
  tenant_id      uuid not null references platform.tenant (id),
  run_id         uuid not null,
  material_id    uuid not null,
  parameter_code text not null,
  value          numeric not null,
  target_id      uuid not null,
  z              numeric not null,
  rules          text[] not null,
  constraint qc_result_pkey primary key (run_id, material_id, parameter_code),
  constraint qc_result_run_fk foreign key (tenant_id, run_id) references quality.qc_run (tenant_id, id),
  constraint qc_result_material_fk foreign key (tenant_id, material_id) references quality.qc_material (tenant_id, id),
  constraint qc_result_target_fk foreign key (tenant_id, target_id) references quality.qc_target (tenant_id, id),
  constraint qc_result_rules_check check (rules <@ array['1-2s', '1-3s', '2-2s', 'R-4s', '4-1s', '10x']::text[])
);

select platform.enable_tenant_isolation('quality.qc_result');

create index qc_result_chart_idx on quality.qc_result (tenant_id, material_id, parameter_code);

-- A rejected run's violation: open, holding the test on the analyzer, until resolved with the
-- corrective action after a later run that failed no rejection rule (REQ-QUAL-005).
create table quality.qc_violation (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  run_id            uuid not null,
  analyzer_id       uuid not null,
  test_id           uuid not null,
  rules             text[] not null,
  raised_at         timestamptz not null,
  resolved_at       timestamptz,
  resolved_by       uuid,
  corrective_action text,
  resolving_run_id  uuid,
  version           integer not null,
  constraint qc_violation_run_key unique (tenant_id, run_id),
  constraint qc_violation_run_fk foreign key (tenant_id, run_id) references quality.qc_run (tenant_id, id),
  constraint qc_violation_resolving_run_fk foreign key (tenant_id, resolving_run_id) references quality.qc_run (tenant_id, id),
  constraint qc_violation_rules_check check (
    cardinality(rules) between 1 and 5 and rules <@ array['1-3s', '2-2s', 'R-4s', '4-1s', '10x']::text[]
  ),
  constraint qc_violation_resolved check (
    (resolved_at is null and resolved_by is null and corrective_action is null and resolving_run_id is null)
    or (resolved_at >= raised_at and resolved_by is not null and resolving_run_id is not null
      and length(corrective_action) between 1 and 2000)
  ),
  constraint qc_violation_version_check check (version > 0)
);

select platform.enable_tenant_isolation('quality.qc_violation');
grant update (resolved_at, resolved_by, corrective_action, resolving_run_id, version) on quality.qc_violation to labos_app;

create index qc_violation_open_idx on quality.qc_violation (tenant_id, analyzer_id, test_id) where resolved_at is null;
create index qc_violation_list_idx on quality.qc_violation (tenant_id, raised_at desc);
