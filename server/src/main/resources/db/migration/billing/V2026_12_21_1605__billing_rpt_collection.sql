-- Money taken and refunded at each site, one row a movement, for MIS (implementation guide §22.18,
-- ADR-086). Taken: bill payments other than from an advance, which was counted when it was paid, and
-- advances. Refunded: refunds issued, when they were issued. Never the patient.

create view billing.rpt_collection with (security_invoker = true) as
select b.tenant_id, b.site_id, p.method, p.amount_paise as taken_paise, 0::bigint as refunded_paise, p.received_at as at
  from billing.payment p
  join billing.bill b on b.tenant_id = p.tenant_id and b.id = p.bill_id
 where p.method <> 'advance'
union all
select tenant_id, site_id, method, amount_paise, 0, received_at
  from billing.advance
union all
select tenant_id, site_id, method, 0, amount_paise, decided_at
  from billing.refund
 where status = 'issued' and amount_paise > 0;

-- Money by when it moved, which MIS adds up.
create index payment_received_idx on billing.payment (tenant_id, received_at);
create index advance_site_received_idx on billing.advance (tenant_id, site_id, received_at);
