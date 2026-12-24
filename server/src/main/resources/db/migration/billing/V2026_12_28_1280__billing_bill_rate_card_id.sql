-- The rate card a bill was made on, by its ID, so a client's account stays whole when the card is renamed
-- (REQ-BILL-031, ADR-156). A bill issued before this has only the card's name.
alter table billing.bill
  add column rate_card_id uuid,
  add constraint bill_rate_card_id_named check (rate_card_id is null or rate_card_name is not null);

create index bill_rate_card_idx on billing.bill (tenant_id, rate_card_id, issued_at) where rate_card_id is not null;
