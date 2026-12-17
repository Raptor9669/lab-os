-- Rate cards besides the walk-in card: schemes, companies, B2B clients and camps (REQ-PRIC-004,
-- REQ-PRIC-005, ADR-051, guide §22.10).
--
-- Each card has a name, a status, a rule for tests it has no price for, and may ask the desk for a
-- reference under a label the lab sets. The walk-in card has none of these: it prices every visit
-- not made on another card. A card is retired, never deleted, because visits name it.

alter table pricing.rate_card
  add column name               text,
  add column status             text not null default 'active',
  add column reference_label    text,
  add column unlisted_tests     text not null default 'refused',
  add column updated_at         timestamptz,
  add column updated_by         uuid,
  add column version            integer not null default 0;

alter table pricing.rate_card drop constraint rate_card_kind_known;

alter table pricing.rate_card
  add constraint rate_card_kind_known check (kind in ('walk_in', 'scheme', 'corporate', 'b2b', 'camp')),
  add constraint rate_card_status_known check (status in ('active', 'retired')),
  add constraint rate_card_unlisted_known check (unlisted_tests in ('refused', 'walk_in')),
  -- Only the walk-in card has no name, and it is always active, asks for nothing and falls back to nothing.
  add constraint rate_card_walk_in_plain check (
    (kind = 'walk_in') = (name is null)
    and (kind <> 'walk_in' or (status = 'active' and reference_label is null and unlisted_tests = 'refused'))
  ),
  add constraint rate_card_name_length check (char_length(name) between 1 and 60),
  add constraint rate_card_reference_label_length check (char_length(reference_label) between 1 and 40),
  add constraint rate_card_version check (version >= 0);

-- Two cards of a lab never share a name, whatever its case.
create unique index rate_card_name_idx on pricing.rate_card (tenant_id, lower(name)) where name is not null;

-- A card's settings change; its kind and when it was made never do.
grant update (name, status, reference_label, unlisted_tests, updated_at, updated_by, version) on pricing.rate_card to labos_app;

-- A row with no amount takes the test off its card from its start. The walk-in card never has
-- one: a test leaves the walk-in card only by leaving the catalogue (ADR-051).
alter table pricing.rate_card_item alter column amount_paise drop not null;

comment on column pricing.rate_card_item.amount_paise is
  'The price in paise from effective_from; null when the test comes off the card from then (ADR-051).';
