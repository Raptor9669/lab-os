-- Visits for MIS and the TAT board (implementation guide §22.18, ADR-086): when and where each was
-- registered and its priority, never its patient. It reads as the person asking, so row-level
-- security applies to them.

create view orders.rpt_visit with (security_invoker = true) as
select id, tenant_id, site_id, number, priority, created_at as registered_at
  from orders.visit;

-- A site's visits by when they were registered, which MIS counts by day.
create index visit_site_registered_idx on orders.visit (tenant_id, site_id, created_at);
