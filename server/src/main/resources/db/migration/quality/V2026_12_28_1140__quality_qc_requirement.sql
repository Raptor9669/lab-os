-- What happens to an analyzer's results when no QC run of their test passed in the hours before they were measured
-- (REQ-QUAL-017, ADR-145): nothing, a warning, or they wait. A lab with no row warns, over 24 hours.
create table quality.qc_requirement (
  tenant_id    uuid primary key references platform.tenant (id),
  when_missing text not null,
  within_hours integer not null,
  set_at       timestamptz not null,
  set_by       uuid not null,
  constraint qc_requirement_when_missing_check check (when_missing in ('ignore', 'warn', 'hold')),
  constraint qc_requirement_within_hours_check check (within_hours between 1 and 168)
);
select platform.enable_tenant_isolation('quality.qc_requirement');
grant update (when_missing, within_hours, set_at, set_by) on quality.qc_requirement to labos_app;
