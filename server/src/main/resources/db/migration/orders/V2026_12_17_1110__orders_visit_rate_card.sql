-- The rate card a visit is priced on, as it was when the visit was made, and the reference the
-- card asked for (REQ-ORDR-004, ADR-051). A visit at the walk-in rate names no card.

alter table orders.visit
  add column rate_card_kind            text not null default 'walk_in',
  add column rate_card_id              uuid,
  add column rate_card_name            text,
  add column rate_card_reference_label text,
  add column rate_card_reference       text;

-- Visits made from now on say their card's kind themselves.
alter table orders.visit alter column rate_card_kind drop default;

alter table orders.visit
  add constraint visit_rate_card_kind_known check (rate_card_kind in ('walk_in', 'scheme', 'corporate', 'b2b', 'camp')),
  add constraint visit_rate_card_named check (
    (rate_card_kind = 'walk_in') = (rate_card_id is null)
    and (rate_card_id is null) = (rate_card_name is null)
  ),
  -- A reference comes with the label the card asked for it under, and only on a card.
  add constraint visit_rate_card_reference check (
    (rate_card_reference is null) = (rate_card_reference_label is null)
    and (rate_card_reference is null or rate_card_id is not null)
  ),
  add constraint visit_rate_card_reference_format check (rate_card_reference ~ '^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$');
