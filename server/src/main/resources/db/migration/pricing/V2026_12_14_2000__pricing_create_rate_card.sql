-- The pricing schema: the lab's walk-in rate card (REQ-PRIC-001, ADR-038, guide §22.10).
--
-- A rate card prices the lab's tests (catalog.test, by ID: modules share no foreign keys). Each
-- price is a row that takes effect from a moment; setting a price adds a row, and no row is ever
-- changed or deleted, so what was in effect at any moment can always be told.

create schema pricing;
grant usage on schema pricing to labos_app;

alter default privileges for role labos_owner in schema pricing
  grant select, insert on tables to labos_app;

create table pricing.rate_card (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  kind       text not null,
  created_at timestamptz not null,
  created_by uuid,
  constraint rate_card_tenant_id_key unique (tenant_id, id),
  constraint rate_card_kind_known check (kind in ('walk_in'))
);

select platform.enable_tenant_isolation('pricing.rate_card');

-- One walk-in card per lab; the other kinds come with July's rate cards (ADR-038).
create unique index rate_card_walk_in_idx on pricing.rate_card (tenant_id) where kind = 'walk_in';

create table pricing.rate_card_item (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  rate_card_id   uuid not null,
  test_id        uuid not null,
  amount_paise   bigint not null,
  effective_from timestamptz not null,
  set_at         timestamptz not null,
  set_by         uuid,
  constraint rate_card_item_card_fk foreign key (tenant_id, rate_card_id) references pricing.rate_card (tenant_id, id),
  constraint rate_card_item_amount check (amount_paise between 0 and 100000000),
  -- A price takes effect when it is set or later, never before.
  constraint rate_card_item_not_backdated check (effective_from >= set_at)
);

select platform.enable_tenant_isolation('pricing.rate_card_item');

-- The price in effect: the latest start that has passed, and of two that start together, the later set.
create index rate_card_item_effective_idx
  on pricing.rate_card_item (tenant_id, rate_card_id, test_id, effective_from desc, set_at desc);
