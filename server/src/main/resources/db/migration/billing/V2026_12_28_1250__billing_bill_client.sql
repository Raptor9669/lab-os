-- Whom a bill is made out to, copied from its rate card when it is issued (REQ-BILL-030, ADR-153).
alter table billing.bill
  add column client_name    text,
  add column client_address text,
  add column client_gstin   text,
  add constraint bill_client_named check (client_name is not null or num_nonnulls(client_address, client_gstin) = 0),
  add constraint bill_client_on_card check (client_name is null or rate_card_name is not null);
