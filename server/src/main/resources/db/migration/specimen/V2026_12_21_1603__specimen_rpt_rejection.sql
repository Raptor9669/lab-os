-- Rejected samples for MIS (implementation guide §22.18, ADR-086): the site, the reason and when.

create view specimen.rpt_rejection with (security_invoker = true) as
select r.tenant_id, r.specimen_id, s.site_id, r.reason, r.rejected_at
  from specimen.rejection r
  join specimen.specimen s on s.tenant_id = r.tenant_id and s.id = r.specimen_id;

create index rejection_rejected_idx on specimen.rejection (tenant_id, rejected_at);
