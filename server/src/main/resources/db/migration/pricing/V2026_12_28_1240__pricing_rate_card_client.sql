-- Whom a card's bills are made out to, such as a company or a hospital (REQ-PRIC-009, ADR-153): its legal name,
-- and its address and GSTIN when it has them. A bill copies them when it is issued.
alter table pricing.rate_card
  add column client_name    text,
  add column client_address text,
  add column client_gstin   text,
  add constraint rate_card_client_named check (client_name is not null or num_nonnulls(client_address, client_gstin) = 0),
  add constraint rate_card_client_not_walk_in check (kind <> 'walk_in' or client_name is null),
  add constraint rate_card_client_name_length check (char_length(client_name) between 1 and 200),
  add constraint rate_card_client_address_length check (char_length(client_address) between 1 and 300),
  add constraint rate_card_client_gstin_format check (client_gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$');

grant update (client_name, client_address, client_gstin) on pricing.rate_card to labos_app;
