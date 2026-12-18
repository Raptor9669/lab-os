-- Test versions for MIS and the TAT board (implementation guide §22.18, ADR-086): each version's test
-- code, name and turnaround targets in hours, routine and, when it has one, urgent.

create view catalog.rpt_test_version with (security_invoker = true) as
select v.id, v.tenant_id, v.test_id, t.code, v.name, v.tat_routine_hours, v.tat_urgent_hours
  from catalog.test_version v
  join catalog.test t on t.tenant_id = v.tenant_id and t.id = v.test_id;
