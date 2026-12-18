-- Test results and critical alerts for MIS and the TAT board (implementation guide §22.18, ADR-086):
-- each test's site, visit, sample, version, stage and times, and each alert's times, never the
-- patient or a value.

create view results.rpt_test_result with (security_invoker = true) as
select id, tenant_id, site_id, visit_id, sample_id, test_version_id, status, collected_at, received_at, validated_at
  from results.test_result;

create view results.rpt_critical_alert with (security_invoker = true) as
select a.id, a.tenant_id, t.site_id, a.opened_at, a.due_at, a.closed_at, a.closed_as
  from results.critical_alert a
  join results.test_result t on t.tenant_id = a.tenant_id and t.id = a.test_result_id;

-- A site's tests not yet validated, which the TAT board lists.
create index test_result_open_idx on results.test_result (tenant_id, site_id, received_at) where status <> 'validated';

-- A site's validated tests by when, which MIS times.
create index test_result_validated_idx on results.test_result (tenant_id, site_id, validated_at) where status = 'validated';

-- Alerts by when they were opened, which MIS counts.
create index critical_alert_opened_idx on results.critical_alert (tenant_id, opened_at);
