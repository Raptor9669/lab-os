-- Panels of a visit (REQ-ORDR-020, ADR-113, guide §22.11).
--
-- The visit keeps each panel it has every test of as the panel was then, and each of those tests
-- points at it. The report heads them with the panel's name. A test is in at most one panel; a panel
-- has no price, and its tests keep theirs, or their package's.

create table orders.visit_panel (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  visit_id   uuid not null,
  -- The panel's place among the visit's panels, from 1, in the order of their first tests.
  line       smallint not null,
  panel_id   uuid not null,
  panel_code text not null,
  panel_name text not null,
  created_at timestamptz not null,
  constraint visit_panel_tenant_id_key unique (tenant_id, id),
  constraint visit_panel_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint visit_panel_line_key unique (visit_id, line),
  constraint visit_panel_once unique (visit_id, panel_id),
  constraint visit_panel_line_positive check (line > 0)
);

select platform.enable_tenant_isolation('orders.visit_panel');

alter table orders.order_item
  add column visit_panel_id uuid,
  add constraint order_item_panel_fk foreign key (tenant_id, visit_panel_id) references orders.visit_panel (tenant_id, id);
