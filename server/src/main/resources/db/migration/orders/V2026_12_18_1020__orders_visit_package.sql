-- Packages ordered at a visit (REQ-ORDR-005, ADR-052, guide §22.11).
--
-- The visit keeps each package as it was, with the price quoted then; the package's tests are the
-- visit's items, each pointing at its package and carrying no price of its own. A test ordered on
-- its own carries its price and no package. The visit's total is both together.

create table orders.visit_package (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  visit_id     uuid not null,
  -- The package's place among the visit's packages, from 1, in the order the desk added them.
  line         smallint not null,
  package_id   uuid not null,
  package_code text not null,
  package_name text not null,
  amount_paise bigint not null,
  created_at   timestamptz not null,
  constraint visit_package_tenant_id_key unique (tenant_id, id),
  constraint visit_package_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint visit_package_line_key unique (visit_id, line),
  constraint visit_package_once unique (visit_id, package_id),
  constraint visit_package_line_positive check (line > 0),
  constraint visit_package_amount check (amount_paise between 0 and 100000000)
);

select platform.enable_tenant_isolation('orders.visit_package');

alter table orders.order_item
  add column visit_package_id uuid,
  alter column amount_paise drop not null,
  add constraint order_item_package_fk foreign key (tenant_id, visit_package_id) references orders.visit_package (tenant_id, id),
  -- A test is priced on its own or by its package, never both.
  add constraint order_item_priced_once check ((visit_package_id is null) = (amount_paise is not null));
