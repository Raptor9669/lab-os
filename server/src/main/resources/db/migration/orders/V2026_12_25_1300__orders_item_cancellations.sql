-- Cancelling a visit's tests (ADR-100): the item's status becomes cancelled, and each cancellation
-- is kept with why, by whom, when, and the status the test had. A test a signed report has carried
-- is never cancelled, even while that report is being amended and the test is back at the bench,
-- so the item remembers that it was reported.

alter table orders.order_item add column reported boolean not null default false;
update orders.order_item set reported = true where status in ('authorised', 'released', 'delivered');
grant update (reported) on orders.order_item to labos_app;

create table orders.item_cancellation (
  order_item_id   uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  visit_id        uuid not null,
  previous_status text not null,
  reason          text not null,
  cancelled_by    uuid not null,
  cancelled_at    timestamptz not null,
  constraint item_cancellation_item_fk foreign key (order_item_id) references orders.order_item (id),
  constraint item_cancellation_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint item_cancellation_by_fk foreign key (tenant_id, cancelled_by) references platform.app_user (tenant_id, id),
  constraint item_cancellation_previous_check check (previous_status in (
    'ordered', 'in_process', 'sent_out', 'result_received', 'resulted', 'technically_validated'
  )),
  constraint item_cancellation_reason_check check (char_length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('orders.item_cancellation');

create index item_cancellation_visit_idx on orders.item_cancellation (tenant_id, visit_id);
