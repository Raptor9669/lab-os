-- Reports, their signed versions and their deliveries for MIS and the TAT board (implementation guide
-- §22.18, ADR-086): each report's visit, site and stage, when each version was signed, and when each
-- delivery was sent; never the patient, the recipient or the content.

create view reporting.rpt_report with (security_invoker = true) as
select id, tenant_id, visit_id, site_id, status, amends is not null as being_amended
  from reporting.report;

create view reporting.rpt_report_version with (security_invoker = true) as
select v.tenant_id, r.visit_id, v.number, v.interim, v.signed_at
  from reporting.report_version v
  join reporting.report r on r.tenant_id = v.tenant_id and r.id = v.report_id;

create view reporting.rpt_delivery with (security_invoker = true) as
select d.tenant_id, r.visit_id, d.channel, d.status, d.sent_at
  from reporting.delivery d
  join reporting.report r on r.tenant_id = d.tenant_id and r.id = d.report_id;

-- A site's reports not yet authorised, whose validated tests the TAT board lists.
create index report_open_idx on reporting.report (tenant_id, site_id, status) where status <> 'authorised';
