-- How much a client on credit may owe before the lab wants to know (REQ-PRIC-010, ADR-156). It stops nothing.
alter table pricing.rate_card
  add column credit_limit_paise bigint,
  add constraint rate_card_credit_limit_on_credit check (credit_limit_paise is null or on_credit),
  add constraint rate_card_credit_limit_range check (credit_limit_paise between 100 and 10000000000);

grant update (credit_limit_paise) on pricing.rate_card to labos_app;
