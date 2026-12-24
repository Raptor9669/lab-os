-- Whether every test of a visit was cancelled, so MIS doesn't count it as work the site did (ADR-151).
create or replace view orders.rpt_visit with (security_invoker = true) as
select v.id, v.tenant_id, v.site_id, v.number, v.priority, v.created_at as registered_at,
       not exists (
         select from orders.order_item i
          where i.tenant_id = v.tenant_id and i.visit_id = v.id and i.status <> 'cancelled'
       ) as cancelled
  from orders.visit v;
