-- Package prices on each rate card (REQ-PRIC-006, ADR-052, guide §22.10).
--
-- As with a test's prices: each row takes effect from a moment, setting a price adds a row, and no
-- row ever changes or is deleted. A row with no amount takes the package off a card other than
-- walk-in from its start. Packages are catalog.package, by ID: modules share no foreign keys.

create table pricing.rate_card_package_price (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  rate_card_id   uuid not null,
  package_id     uuid not null,
  amount_paise   bigint,
  effective_from timestamptz not null,
  set_at         timestamptz not null,
  set_by         uuid,
  constraint rate_card_package_price_card_fk foreign key (tenant_id, rate_card_id) references pricing.rate_card (tenant_id, id),
  constraint rate_card_package_price_amount check (amount_paise between 0 and 100000000),
  constraint rate_card_package_price_not_backdated check (effective_from >= set_at)
);

select platform.enable_tenant_isolation('pricing.rate_card_package_price');

create index rate_card_package_price_effective_idx
  on pricing.rate_card_package_price (tenant_id, rate_card_id, package_id, effective_from desc, set_at desc);

comment on column pricing.rate_card_package_price.amount_paise is
  'The price in paise from effective_from; null when the package comes off the card from then (ADR-052).';
