-- The billing schema: Bills of Supply for visits, and the payments against them (REQ-BILL-001 to
-- REQ-BILL-005, ADR-040, guide §22.12).
--
-- A bill copies its lines and patient from the visit, so it reads as it was issued whatever
-- happens later. Visits and patients are other modules' rows, held by ID: modules share no foreign
-- keys, except to the tenancy and sites that every module's rows belong to.

create schema billing;
grant usage on schema billing to labos_app;

-- Read and insert only: bills, their lines and payments never change. The two tables that must
-- change grant update on themselves below.
alter default privileges for role labos_owner in schema billing
  grant select, insert on tables to labos_app;

-- How a site's bill numbers start, once the lab admin set it or the site's first bill took the
-- site's code. It changes only until the site's first bill (ADR-040).
create table billing.bill_prefix (
  tenant_id uuid not null,
  site_id   uuid not null,
  prefix    text not null,
  set_at    timestamptz not null,
  set_by    uuid,
  constraint bill_prefix_pkey primary key (tenant_id, site_id),
  constraint bill_prefix_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint bill_prefix_key unique (tenant_id, prefix),
  -- With `/2627/000123` after it, a bill number fits in 16 characters (guide §6.4).
  constraint bill_prefix_format check (prefix ~ '^[A-Z][A-Z0-9]{0,3}$')
);

select platform.enable_tenant_isolation('billing.bill_prefix');
grant update on billing.bill_prefix to labos_app;

-- The last bill number given at each site in each financial year, April to March in IST, by the
-- year it starts in. A bill's transaction locks its site's row for the year, so two bills never
-- share a number, and one that rolls back leaves no gap (guide §6.4).
create table billing.bill_series (
  tenant_id      uuid not null,
  site_id        uuid not null,
  financial_year smallint not null,
  last_value     integer not null,
  constraint bill_series_pkey primary key (tenant_id, site_id, financial_year),
  constraint bill_series_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint bill_series_year check (financial_year between 2000 and 2099),
  constraint bill_series_positive check (last_value > 0)
);

select platform.enable_tenant_isolation('billing.bill_series');
grant update on billing.bill_series to labos_app;

create table billing.bill (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  site_id        uuid not null,
  number         text not null,
  financial_year smallint not null,
  visit_id       uuid not null,
  visit_number   text not null,
  -- The patient as the visit recorded them.
  patient_id     uuid not null,
  patient_number text not null,
  patient_name   text not null,
  total_paise    bigint not null,
  issued_at      timestamptz not null,
  issued_by      uuid,
  constraint bill_tenant_id_key unique (tenant_id, id),
  constraint bill_number_key unique (tenant_id, number),
  -- One bill per visit, until cancelling and re-billing come in July (ADR-040).
  constraint bill_visit_key unique (tenant_id, visit_id),
  constraint bill_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  -- Letters, digits and `/`, at most 16 characters (CGST Rule 49, guide §6.4).
  constraint bill_number_format check (number ~ '^[A-Z][A-Z0-9]{0,3}/[0-9]{4}/[0-9]{6}$'),
  constraint bill_financial_year check (financial_year between 2000 and 2099),
  constraint bill_total check (total_paise >= 0)
);

select platform.enable_tenant_isolation('billing.bill');

create index bill_site_idx on billing.bill (tenant_id, site_id, issued_at);

create table billing.bill_line (
  tenant_id    uuid not null,
  bill_id      uuid not null,
  -- The visit's item's place, from 1.
  line         smallint not null,
  test_code    text not null,
  test_name    text not null,
  amount_paise bigint not null,
  constraint bill_line_pkey primary key (bill_id, line),
  constraint bill_line_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint bill_line_positive check (line > 0),
  constraint bill_line_amount check (amount_paise between 0 and 100000000)
);

select platform.enable_tenant_isolation('billing.bill_line');

create table billing.payment (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  bill_id      uuid not null,
  -- The bill's patient, for the cash taken from them in a day (ADR-040).
  patient_id   uuid not null,
  method       text not null,
  amount_paise bigint not null,
  -- The UPI reference the patient's app showed, in capitals; null for cash.
  reference    text,
  received_at  timestamptz not null,
  received_by  uuid,
  constraint payment_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  -- A UPI payment is recorded once per lab.
  constraint payment_reference_key unique (tenant_id, reference),
  constraint payment_method_known check (method in ('cash', 'upi')),
  constraint payment_reference_for_upi check ((method = 'upi') = (reference is not null)),
  constraint payment_reference_format check (reference ~ '^[A-Z0-9]{6,35}$'),
  constraint payment_amount_positive check (amount_paise > 0)
);

select platform.enable_tenant_isolation('billing.payment');

create index payment_bill_idx on billing.payment (bill_id, received_at);
create index payment_cash_idx on billing.payment (tenant_id, patient_id, received_at) where method = 'cash';
