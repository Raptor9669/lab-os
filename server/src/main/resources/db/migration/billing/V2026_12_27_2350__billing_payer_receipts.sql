-- A payer's money for one bill or many (REQ-BILL-020, ADR-136): a bank transfer, or a cheque, which pays
-- nothing until the bank clears it, with the tax the payer deducted at source, if any. Once the money
-- is in, each bill gets its payments, which never change; a returned cheque never made any.
create table billing.payer_receipt (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  -- Who paid, as the staff member wrote it: a company, a hospital, a scheme or a patient's family.
  payer_name         text not null,
  method             text not null,
  -- The transfer's UTR, or the cheque's number.
  reference          text not null,
  -- The bank a cheque is drawn on, whose numbers alone aren't unique.
  bank_name          text,
  -- The date on the cheque, or the transfer's.
  dated_on           date not null,
  money_paise        bigint not null,
  tax_paise          bigint not null,
  status             text not null,
  recorded_at        timestamptz not null,
  recorded_by        uuid not null,
  -- When the money was in, or the cheque came back.
  settled_at         timestamptz,
  settled_by         uuid,
  return_reason      text,
  -- The number of the payer's certificate of the tax it deducted; null until it comes.
  tax_certificate    text,
  tax_certificate_at timestamptz,
  tax_certificate_by uuid,
  version            integer not null default 1,
  constraint payer_receipt_tenant_id_key unique (tenant_id, id),
  constraint payer_receipt_payer_length check (char_length(payer_name) between 1 and 100),
  constraint payer_receipt_method_known check (method in ('bank-transfer', 'cheque')),
  constraint payer_receipt_reference_format check (
    case method
      when 'cheque' then reference ~ '^[0-9]{6}$'
      else reference ~ '^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$'
    end
  ),
  constraint payer_receipt_bank_for_cheque check ((method = 'cheque') = (bank_name is not null)),
  constraint payer_receipt_bank_length check (char_length(bank_name) between 1 and 60),
  constraint payer_receipt_amounts check (money_paise > 0 and tax_paise >= 0),
  constraint payer_receipt_status_known check (status in ('waiting', 'recorded', 'returned')),
  constraint payer_receipt_cheque_waits check (method = 'cheque' or status = 'recorded'),
  constraint payer_receipt_settled_whole check (
    (status = 'waiting') = (settled_at is null) and (settled_at is null) = (settled_by is null)
  ),
  constraint payer_receipt_return_reason check ((status = 'returned') = (return_reason is not null)),
  constraint payer_receipt_return_reason_length check (char_length(return_reason) between 1 and 200),
  constraint payer_receipt_certificate_whole check (
    (tax_certificate is null) = (tax_certificate_at is null) and (tax_certificate is null) = (tax_certificate_by is null)
  ),
  constraint payer_receipt_certificate_for_tax check (tax_certificate is null or (tax_paise > 0 and status = 'recorded')),
  constraint payer_receipt_certificate_length check (char_length(tax_certificate) between 1 and 50)
);

select platform.enable_tenant_isolation('billing.payer_receipt');
grant update (status, settled_at, settled_by, return_reason, tax_certificate, tax_certificate_at, tax_certificate_by, version)
  on billing.payer_receipt to labos_app;

-- A transfer is recorded once; a cheque too, but for one the bank returned and is presented again.
create unique index payer_receipt_transfer_key on billing.payer_receipt (tenant_id, reference) where method = 'bank-transfer';
create unique index payer_receipt_cheque_key on billing.payer_receipt (tenant_id, lower(bank_name), reference)
  where method = 'cheque' and status <> 'returned';
create index payer_receipt_recorded_idx on billing.payer_receipt (tenant_id, recorded_at desc);

create table billing.payer_receipt_line (
  tenant_id        uuid not null,
  payer_receipt_id uuid not null,
  bill_id          uuid not null,
  -- Of the money, what goes to this bill, and of the tax deducted.
  amount_paise     bigint not null,
  tax_paise        bigint not null,
  constraint payer_receipt_line_pkey primary key (payer_receipt_id, bill_id),
  constraint payer_receipt_line_receipt_fk foreign key (tenant_id, payer_receipt_id)
    references billing.payer_receipt (tenant_id, id),
  constraint payer_receipt_line_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint payer_receipt_line_amounts check (amount_paise >= 0 and tax_paise >= 0 and amount_paise + tax_paise > 0)
);

select platform.enable_tenant_isolation('billing.payer_receipt_line');
create index payer_receipt_line_bill_idx on billing.payer_receipt_line (tenant_id, bill_id);

-- A receipt's payments name it, and it carries their reference. Tax deducted settles its bill as money
-- does, though none came: the payer paid it to the government in the lab's name.
alter table billing.payment
  add column payer_receipt_id uuid,
  add constraint payment_payer_receipt_fk foreign key (tenant_id, payer_receipt_id)
    references billing.payer_receipt (tenant_id, id),
  drop constraint payment_method_known,
  add constraint payment_method_known
    check (method in ('cash', 'upi', 'upi-gateway', 'card', 'bank-transfer', 'advance', 'cheque', 'tax-deducted')),
  drop constraint payment_reference_by_method,
  add constraint payment_reference_by_method
    check ((method in ('cash', 'advance') or payer_receipt_id is not null) = (reference is null)),
  add constraint payment_from_payer_receipt check (
    case
      when method in ('cheque', 'tax-deducted') then payer_receipt_id is not null
      when method = 'bank-transfer' then true
      else payer_receipt_id is null
    end
  );

create index payment_payer_receipt_idx on billing.payment (payer_receipt_id) where payer_receipt_id is not null;

-- A payer's bills are found by the rate card they name, those still due first.
create index bill_rate_card_name_idx on billing.bill (tenant_id, rate_card_name) where rate_card_name is not null;

-- The gateway may confirm an old QR's payment while a cheque for the same bill waits.
alter table billing.unmatched_payment
  drop constraint unmatched_payment_reason_known,
  add constraint unmatched_payment_reason_known
    check (reason in ('bill-cancelled', 'cancellation-waiting', 'cheque-waiting', 'more-than-due', 'reference-used'));

-- Tax a payer deducted is no money taken, so MIS doesn't count it as such.
create or replace view billing.rpt_collection with (security_invoker = true) as
select b.tenant_id, b.site_id, p.method, p.amount_paise as taken_paise, 0::bigint as refunded_paise, p.received_at as at
  from billing.payment p
  join billing.bill b on b.tenant_id = p.tenant_id and b.id = p.bill_id
 where p.method not in ('advance', 'tax-deducted')
union all
select tenant_id, site_id, method, amount_paise, 0, received_at
  from billing.advance
union all
select tenant_id, site_id, method, 0, amount_paise, decided_at
  from billing.refund
 where status = 'issued' and amount_paise > 0;

-- The retention engine reads the receipts to know which bills they cover (ADR-115), and deletes none.
grant select on billing.payer_receipt_line to labos_retention;
