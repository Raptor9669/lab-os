-- A rate card whose payer settles later, such as a company each month (REQ-PRIC-008, ADR-136): the
-- reports of visits on it aren't held for dues. The walk-in card is never on credit.
alter table pricing.rate_card
  add column on_credit boolean not null default false,
  add constraint rate_card_walk_in_not_on_credit check (kind <> 'walk_in' or not on_credit);

grant update (on_credit) on pricing.rate_card to labos_app;
