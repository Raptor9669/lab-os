-- A visit whose patient withdrew their consent to testing while its tests were still to be done
-- (REQ-ORDR-021, ADR-133). It is open until they consent again; the desk cancels the tests. Nothing
-- is stopped by the row itself.
create table orders.testing_withdrawal (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  visit_id     uuid not null,
  withdrawn_at timestamptz not null,
  -- When they consented again; null until then.
  ended_at     timestamptz,
  constraint testing_withdrawal_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint testing_withdrawal_ends_after check (ended_at is null or ended_at >= withdrawn_at)
);

select platform.enable_tenant_isolation('orders.testing_withdrawal');

create unique index testing_withdrawal_open_key on orders.testing_withdrawal (tenant_id, visit_id) where ended_at is null;

-- Only its end is ever written after it opens.
revoke update on orders.testing_withdrawal from labos_app;
grant update (ended_at) on orders.testing_withdrawal to labos_app;
