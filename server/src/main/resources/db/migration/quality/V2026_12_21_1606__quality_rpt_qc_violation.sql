-- QC violations for MIS (implementation guide §22.18, ADR-086): when each was raised and resolved.
-- They are the lab's, not a site's, until QC runs record their site.

create view quality.rpt_qc_violation with (security_invoker = true) as
select id, tenant_id, raised_at, resolved_at
  from quality.qc_violation;

create index qc_violation_raised_idx on quality.qc_violation (tenant_id, raised_at);
