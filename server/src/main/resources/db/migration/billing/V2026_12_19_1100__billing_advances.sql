-- Advances (REQ-BILL-010, ADR-054, guide §22.12): money a patient pays before a bill, at a site,
-- acknowledged with a receipt voucher whose number is the site's bill prefix, the financial year
-- and A with five digits, at most 16 characters (CGST Rule 50). An advance is spent as payments of
-- method advance against the patient's bills. Neither changes once recorded.

-- The last receipt number given at each site in each financial year; the advance's transaction locks
-- its site's row for the year, so numbers have no gaps.
create table billing.advance_series (
  tenant_id      uuid not null,
  site_id        uuid not null,
  financial_year smallint not null,
  last_value     integer not null,
  constraint advance_series_pkey primary key (tenant_id, site_id, financial_year),
  constraint advance_series_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint advance_series_year check (financial_year between 2000 and 2099),
  constraint advance_series_positive check (last_value > 0)
);

select platform.enable_tenant_isolation('billing.advance_series');
grant update on billing.advance_series to labos_app;

create table billing.advance (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  site_id        uuid not null,
  number         text not null,
  financial_year smallint not null,
  -- The patient as their record had them; identity's row, held by ID.
  patient_id     uuid not null,
  patient_number text not null,
  patient_name   text not null,
  method         text not null,
  amount_paise   bigint not null,
  -- The UPI reference the patient's app showed, in capitals; null for cash.
  reference      text,
  received_at    timestamptz not null,
  received_by    uuid,
  constraint advance_tenant_id_key unique (tenant_id, id),
  constraint advance_number_key unique (tenant_id, number),
  constraint advance_reference_key unique (tenant_id, reference),
  constraint advance_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint advance_number_format check (number ~ '^[A-Z][A-Z0-9]{0,3}/[0-9]{4}/A[0-9]{5}$'),
  constraint advance_financial_year check (financial_year between 2000 and 2099),
  constraint advance_method_known check (method in ('cash', 'upi')),
  constraint advance_reference_for_upi check ((method = 'upi') = (reference is not null)),
  constraint advance_reference_format check (reference ~ '^[A-Z0-9]{6,35}$'),
  constraint advance_amount check (amount_paise between 1 and 100000000)
);

select platform.enable_tenant_isolation('billing.advance');

create index advance_patient_idx on billing.advance (tenant_id, patient_id, received_at);
create index advance_cash_idx on billing.advance (tenant_id, patient_id, received_at) where method = 'cash';

-- A payment by advance names the advance it comes from, and carries no reference.
alter table billing.payment
  add column advance_id uuid,
  drop constraint payment_method_known,
  add constraint payment_method_known check (method in ('cash', 'upi', 'advance')),
  add constraint payment_advance_fk foreign key (tenant_id, advance_id) references billing.advance (tenant_id, id),
  add constraint payment_advance_for_advance check ((method = 'advance') = (advance_id is not null));

create index payment_advance_idx on billing.payment (advance_id) where advance_id is not null;

-- What is left to pay on each bill (REQ-BILL-011), so dues are listed and totalled without adding up
-- every bill's payments. A bill's row is added when it is issued with something to pay and lowered
-- by each payment under the patient's payments lock (ADR-040). A paid bill keeps its row at zero, as
-- financial records are never deleted (guide §6.1), and the indexes hold only bills still due.
create table billing.bill_due (
  tenant_id  uuid not null,
  bill_id    uuid not null,
  site_id    uuid not null,
  patient_id uuid not null,
  issued_at  timestamptz not null,
  due_paise  bigint not null,
  constraint bill_due_pkey primary key (bill_id),
  constraint bill_due_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint bill_due_not_negative check (due_paise >= 0)
);

select platform.enable_tenant_isolation('billing.bill_due');
grant update (due_paise) on billing.bill_due to labos_app;

create index bill_due_site_idx on billing.bill_due (tenant_id, site_id, issued_at, bill_id) where due_paise > 0;
create index bill_due_patient_idx on billing.bill_due (tenant_id, patient_id, issued_at) where due_paise > 0;

insert into billing.bill_due (tenant_id, bill_id, site_id, patient_id, issued_at, due_paise)
select b.tenant_id, b.id, b.site_id, b.patient_id, b.issued_at, b.total_paise - coalesce(sum(p.amount_paise), 0)
from billing.bill b
left join billing.payment p on p.bill_id = b.id
group by b.tenant_id, b.id
having b.total_paise - coalesce(sum(p.amount_paise), 0) > 0;
