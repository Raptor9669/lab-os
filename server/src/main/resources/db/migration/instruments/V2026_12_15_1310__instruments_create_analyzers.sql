-- The instruments schema: the lab's analyzers, their test mappings, the samples their order
-- caches hold, every message they send with each result in it, and their interface validations
-- (REQ-INST-005 to REQ-INST-009, ADR-043, guide §22.14).

create schema instruments;
grant usage on schema instruments to labos_app;

-- Read and insert only, unless a table grants more below: nothing here is ever deleted.
alter default privileges for role labos_owner in schema instruments
  grant select, insert on tables to labos_app;

-- An analyzer, reached by a Lab Connect device and at that device's site. A new analyzer is being
-- validated; once a signatory approves its interface validation it is live, from live_since, and
-- it is retired rather than deleted. A new dialect sends it back to validation. The device is
-- connect's, so it has no foreign key here.
create table instruments.analyzer (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  site_id     uuid not null,
  device_id   uuid not null,
  name        text not null,
  make        text not null,
  model       text not null,
  link_mode   text not null,
  host        text not null,
  port        integer not null,
  dialect     text not null,
  status      text not null,
  live_since  timestamptz,
  created_at  timestamptz not null,
  created_by  uuid not null,
  updated_at  timestamptz not null,
  updated_by  uuid not null,
  version     integer not null,
  constraint analyzer_tenant_id_key unique (tenant_id, id),
  constraint analyzer_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint analyzer_name_check check (length(name) between 1 and 80),
  constraint analyzer_make_check check (length(make) between 1 and 80 and length(model) between 1 and 80),
  constraint analyzer_link_mode_check check (link_mode in ('connect', 'listen')),
  constraint analyzer_host_check check (length(host) between 1 and 253),
  constraint analyzer_port_check check (port between 1 and 65535),
  constraint analyzer_status_check check (status in ('validating', 'live', 'retired')),
  constraint analyzer_live_since check (
    (status <> 'live' or live_since is not null) and (status <> 'validating' or live_since is null)
  ),
  constraint analyzer_version_check check (version > 0)
);

select platform.enable_tenant_isolation('instruments.analyzer');
grant update (site_id, device_id, name, make, model, link_mode, host, port, dialect, status, live_since, updated_at, updated_by, version)
  on instruments.analyzer to labos_app;

-- The lab's analyzers have names of their own, and two can't listen on one port of one device.
create unique index analyzer_name_key on instruments.analyzer (tenant_id, lower(name)) where status <> 'retired';
create unique index analyzer_listen_port_key on instruments.analyzer (tenant_id, device_id, port)
  where status <> 'retired' and link_mode = 'listen';
create index analyzer_device_idx on instruments.analyzer (tenant_id, device_id) where status <> 'retired';

-- An analyzer's code for one parameter of one of the lab's tests. A signatory approves it, after
-- which only its status changes: it is retired to change it (REQ-INST-006).
create table instruments.test_mapping (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  analyzer_id    uuid not null,
  code           text not null,
  test_id        uuid not null,
  parameter_code text not null,
  status         text not null,
  created_at     timestamptz not null,
  created_by     uuid not null,
  approved_at    timestamptz,
  approved_by    uuid,
  retired_at     timestamptz,
  retired_by     uuid,
  version        integer not null,
  constraint test_mapping_analyzer_fk foreign key (tenant_id, analyzer_id) references instruments.analyzer (tenant_id, id),
  constraint test_mapping_code_check check (length(code) between 1 and 40),
  constraint test_mapping_status_check check (status in ('draft', 'approved', 'retired')),
  constraint test_mapping_approval check ((approved_at is null) = (approved_by is null) and (status <> 'approved' or approved_at is not null)),
  constraint test_mapping_retirement check ((status = 'retired') = (retired_at is not null)),
  constraint test_mapping_version_check check (version > 0)
);

select platform.enable_tenant_isolation('instruments.test_mapping');
grant update (status, approved_at, approved_by, retired_at, retired_by, version) on instruments.test_mapping to labos_app;

-- An analyzer sends each code once.
create unique index test_mapping_code_key on instruments.test_mapping (tenant_id, analyzer_id, code) where status <> 'retired';

-- A sample the lab accepted (ADR-041), and the tests it carries: what an analyzer's order cache
-- is sent, and what its results are matched with.
create table instruments.accepted_sample (
  specimen_id uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  sample_id   text not null,
  site_id     uuid not null,
  visit_id    uuid not null,
  accepted_at timestamptz not null,
  constraint accepted_sample_tenant_id_key unique (tenant_id, specimen_id)
);

select platform.enable_tenant_isolation('instruments.accepted_sample');

create unique index accepted_sample_sample_id_key on instruments.accepted_sample (tenant_id, sample_id);
create index accepted_sample_site_idx on instruments.accepted_sample (tenant_id, site_id, accepted_at);

create table instruments.accepted_test (
  tenant_id       uuid not null references platform.tenant (id),
  specimen_id     uuid not null,
  order_item_id   uuid not null,
  test_version_id uuid not null,
  test_id         uuid not null,
  -- The parameters the version ordered measures, by their codes within the test.
  parameters      text[] not null,
  constraint accepted_test_pkey primary key (specimen_id, order_item_id),
  constraint accepted_test_sample_fk foreign key (tenant_id, specimen_id) references instruments.accepted_sample (tenant_id, specimen_id)
);

select platform.enable_tenant_isolation('instruments.accepted_test');

-- A message an analyzer sent, as its device's agent received it: the LIS01-A2 frames as they came,
-- and the host queries read from them. Kept whole, never changed (REQ-INST-008).
create table instruments.instrument_message (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  analyzer_id       uuid not null,
  device_id         uuid not null,
  device_message_id uuid not null,
  received_at       timestamptz not null,
  stored_at         timestamptz not null,
  frames            bytea not null,
  queries           jsonb not null,
  problem           text,
  constraint instrument_message_tenant_id_key unique (tenant_id, id),
  constraint instrument_message_analyzer_fk foreign key (tenant_id, analyzer_id) references instruments.analyzer (tenant_id, id)
);

select platform.enable_tenant_isolation('instruments.instrument_message');

-- A device sends each message once; a repeat is only acknowledged.
create unique index instrument_message_device_key on instruments.instrument_message (tenant_id, device_id, device_message_id);
create index instrument_message_analyzer_idx on instruments.instrument_message (tenant_id, analyzer_id, stored_at desc);

-- Each result in a message, every value its exact text, and what became of it: received and
-- announced, held while the interface is validated, unmatched and queued, unmapped, not ordered,
-- or quality control.
create table instruments.instrument_result (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  message_id      uuid not null,
  record          integer not null,
  sample_id       text not null,
  code            text not null,
  value           text not null,
  units           text not null,
  reference_range text not null,
  flags           text not null,
  result_status   text not null,
  completed_at    text not null,
  instrument      text not null,
  qc              boolean not null,
  outcome         text not null,
  mapping_id      uuid,
  specimen_id     uuid,
  order_item_id   uuid,
  test_version_id uuid,
  parameter_code  text,
  constraint instrument_result_message_fk foreign key (tenant_id, message_id) references instruments.instrument_message (tenant_id, id),
  constraint instrument_result_outcome_check check (outcome in ('received', 'held', 'unmatched', 'unmapped', 'not-ordered', 'quality-control')),
  constraint instrument_result_matched check (
    (outcome in ('received', 'held')) = (mapping_id is not null and specimen_id is not null and order_item_id is not null
      and test_version_id is not null and parameter_code is not null)
  )
);

select platform.enable_tenant_isolation('instruments.instrument_result');

create index instrument_result_message_idx on instruments.instrument_result (tenant_id, message_id, record);
-- The unmatched queue.
create index instrument_result_unmatched_idx on instruments.instrument_result (tenant_id, id) where outcome = 'unmatched';

-- A signatory's approval of an analyzer's interface validation, with the evidence (REQ-INST-009).
create table instruments.interface_validation (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  analyzer_id uuid not null,
  approved_at timestamptz not null,
  approved_by uuid not null,
  evidence    text not null,
  constraint interface_validation_analyzer_fk foreign key (tenant_id, analyzer_id) references instruments.analyzer (tenant_id, id),
  constraint interface_validation_evidence_check check (length(evidence) between 1 and 2000)
);

select platform.enable_tenant_isolation('instruments.interface_validation');
