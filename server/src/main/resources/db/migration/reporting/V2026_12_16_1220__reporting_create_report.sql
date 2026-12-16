-- Reporting: a report for each visit, drafted as its tests are validated and ready once every one is
-- (implementation guide §22.17, ADR-046).

create schema reporting;
grant usage on schema reporting to labos_app;

alter default privileges for role labos_owner in schema reporting
  grant select, insert on tables to labos_app;

-- A visit's report, and how far its tests are. Its content isn't stored until a signatory signs it:
-- until then it is built from the results, the visit and the site each time it is shown, so it
-- never shows details that have since changed. No patient data: the visit has it.
create table reporting.report (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  visit_id   uuid not null,
  site_id    uuid not null,
  status     text not null,
  -- The visit's tests, those validated, and the validated values outside their ranges.
  tests      integer not null,
  validated  integer not null,
  flagged    integer not null,
  ready_at   timestamptz,
  created_at timestamptz not null,
  updated_at timestamptz not null,
  version    integer not null,
  constraint report_tenant_id_key unique (tenant_id, id),
  constraint report_visit_key unique (tenant_id, visit_id),
  constraint report_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint report_status_check check (status in ('draft', 'ready')),
  constraint report_counts_check check (tests > 0 and validated between 0 and tests and flagged >= 0),
  constraint report_ready_check check ((status = 'ready') = (validated = tests) and (status = 'ready') = (ready_at is not null)),
  constraint report_version_check check (version > 0)
);

select platform.enable_tenant_isolation('reporting.report');
grant update (status, tests, validated, flagged, ready_at, updated_at, version) on reporting.report to labos_app;

create index report_queue_idx on reporting.report (tenant_id, status, updated_at, id);
