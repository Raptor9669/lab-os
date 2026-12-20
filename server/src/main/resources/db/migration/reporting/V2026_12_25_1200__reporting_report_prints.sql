-- The print jobs that carry a report (ADR-082, ADR-098): which report a job printed, so the
-- visit's tests become Released when the printer's device says the job came out, and not before.

create table reporting.report_print (
  tenant_id    uuid not null references platform.tenant (id),
  print_job_id uuid not null,
  report_id    uuid not null,
  version_id   uuid not null,
  requested_at timestamptz not null,
  constraint report_print_pkey primary key (print_job_id),
  constraint report_print_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id)
);

select platform.enable_tenant_isolation('reporting.report_print');
