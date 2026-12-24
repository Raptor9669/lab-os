-- A report whose every test was cancelled has nothing to say (ADR-100): it is cancelled, and waits for
-- no signatory. A test added to the visit later makes it a draft again.
alter table reporting.report
  drop constraint report_status_check,
  add constraint report_status_check check (status in ('draft', 'ready', 'authorised', 'cancelled')),
  drop constraint report_ready_check,
  add constraint report_ready_check check (
    case status
      when 'cancelled' then ready_at is null and authorised_at is null and amends is null and interim_version is null
      else (status <> 'draft') = (validated = tests)
        and (status <> 'draft') = (ready_at is not null)
        and (status = 'authorised' or amends is not null or interim_version is not null) = (authorised_at is not null)
    end
  );

drop index reporting.report_open_idx;
create index report_open_idx on reporting.report (tenant_id, site_id, status) where status in ('draft', 'ready');
