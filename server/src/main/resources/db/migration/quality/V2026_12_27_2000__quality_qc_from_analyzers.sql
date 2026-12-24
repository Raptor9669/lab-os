-- QC values read from analyzers (REQ-QUAL-013, REQ-QUAL-014, ADR-123): the sample ID each analyzer
-- sends for a control, every value it sent and what became of it, and runs nobody entered.

-- A run read from an analyzer was recorded by no one.
alter table quality.qc_run alter column recorded_by drop not null;

-- The sample ID an analyzer sends for a control, and the material it is now. A new lot moves the ID
-- to its material; an ID with none is a control the lab no longer runs.
create table quality.qc_control_id (
  tenant_id   uuid not null references platform.tenant (id),
  analyzer_id uuid not null,
  sample_id   text not null,
  material_id uuid,
  updated_at  timestamptz not null,
  updated_by  uuid not null,
  constraint qc_control_id_pkey primary key (tenant_id, analyzer_id, sample_id),
  constraint qc_control_id_material_fk foreign key (tenant_id, material_id) references quality.qc_material (tenant_id, id),
  constraint qc_control_id_sample_check check (length(sample_id) between 1 and 80 and sample_id = btrim(sample_id))
);

select platform.enable_tenant_isolation('quality.qc_control_id');
grant update (material_id, updated_at, updated_by) on quality.qc_control_id to labos_app;

-- Each QC value an analyzer sent, as its exact text: recorded in a run, waiting for what it needs
-- to be, or dismissed with the reason. Its ID is the instrument result's, so it is read once.
create table quality.qc_reading (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  analyzer_id      uuid not null,
  message_id       uuid not null,
  record           integer not null,
  received_at      timestamptz not null,
  sample_id        text not null,
  code             text not null,
  value            text not null,
  units            text not null,
  status           text not null,
  waiting_for      text,
  run_id           uuid,
  dismissed_at     timestamptz,
  dismissed_by     uuid,
  dismissal_reason text,
  constraint qc_reading_run_fk foreign key (tenant_id, run_id) references quality.qc_run (tenant_id, id),
  constraint qc_reading_waiting_for_check check (
    waiting_for in ('control', 'mapping', 'material', 'target', 'number', 'unit')
  ),
  constraint qc_reading_status_check check (
    (status = 'waiting' and waiting_for is not null and run_id is null and dismissed_at is null)
    or (status = 'recorded' and waiting_for is null and run_id is not null and dismissed_at is null)
    or (status = 'dismissed' and waiting_for is not null and run_id is null and dismissed_at is not null)
  ),
  constraint qc_reading_dismissed_check check (
    (dismissed_at is null) = (dismissed_by is null) and (dismissed_at is null) = (dismissal_reason is null)
    and length(dismissal_reason) between 1 and 500
  )
);

select platform.enable_tenant_isolation('quality.qc_reading');
grant update (status, waiting_for, run_id, dismissed_at, dismissed_by, dismissal_reason) on quality.qc_reading to labos_app;

create index qc_reading_waiting_idx on quality.qc_reading (tenant_id, analyzer_id, received_at, record) where status = 'waiting';
create index qc_reading_run_idx on quality.qc_reading (tenant_id, run_id) where run_id is not null;
