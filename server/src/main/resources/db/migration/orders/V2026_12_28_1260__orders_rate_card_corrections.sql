-- Correcting the rate card a visit was priced on (REQ-ORDR-026, ADR-153): the visit names the right card, its tests and
-- packages still to be done take its prices, and each correction is kept with what the visit came to before.

grant update (rate_card_kind, rate_card_id, rate_card_name, rate_card_reference_label, rate_card_reference) on orders.visit to labos_app;
grant update (amount_paise) on orders.order_item to labos_app;
grant update (amount_paise) on orders.visit_package to labos_app;

create table orders.rate_card_correction (
  id                    uuid primary key,
  tenant_id             uuid not null references platform.tenant (id),
  visit_id              uuid not null,
  previous_card_id      uuid,
  previous_card_name    text,
  previous_reference    text,
  previous_total_paise  bigint not null,
  card_id               uuid,
  card_name             text,
  total_paise           bigint not null,
  reason                text not null,
  corrected_by          uuid not null,
  corrected_at          timestamptz not null,
  constraint rate_card_correction_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint rate_card_correction_by_fk foreign key (tenant_id, corrected_by) references platform.app_user (tenant_id, id),
  constraint rate_card_correction_previous_named check ((previous_card_id is null) = (previous_card_name is null)),
  constraint rate_card_correction_named check ((card_id is null) = (card_name is null)),
  constraint rate_card_correction_totals check (previous_total_paise >= 0 and total_paise >= 0),
  constraint rate_card_correction_reason check (char_length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('orders.rate_card_correction');

create index rate_card_correction_visit_idx on orders.rate_card_correction (tenant_id, visit_id, corrected_at);

-- A price still changes no other way: the transaction that changes it has recorded the correction first.
create function orders.price_changes_by_correction() returns trigger
  language plpgsql
  as $$
begin
  if not exists (
    select 1 from orders.rate_card_correction c
     where c.tenant_id = new.tenant_id and c.visit_id = new.visit_id and c.xmin = pg_current_xact_id()::xid
  ) then
    raise exception 'a price of visit % changes only with a rate-card correction', new.visit_id
      using errcode = 'insufficient_privilege';
  end if;
  return new;
end;
$$;

create trigger order_item_price_changes_by_correction
  before update of amount_paise on orders.order_item
  for each row when (old.amount_paise is distinct from new.amount_paise)
  execute function orders.price_changes_by_correction();

create trigger visit_package_price_changes_by_correction
  before update of amount_paise on orders.visit_package
  for each row when (old.amount_paise is distinct from new.amount_paise)
  execute function orders.price_changes_by_correction();
