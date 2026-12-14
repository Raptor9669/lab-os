-- The orders schema: visits and the tests ordered at them (REQ-ORDR-001, REQ-ORDR-002, ADR-039,
-- guide §22.11).
--
-- A visit keeps a copy of who the patient was when it was made, and each item the test version
-- and the price quoted then, so neither a later correction to the patient nor a later price or
-- version changes what was ordered. Patients, sites and tests are other modules' rows, held by
-- ID: modules share no foreign keys, except to the tenancy that every module's rows belong to.

create schema orders;
grant usage on schema orders to labos_app;

-- Read and insert only: a visit and its items never change. Moving an item's status, from
-- iteration 1.2, grants update on that column alone.
alter default privileges for role labos_owner in schema orders
  grant select, insert on tables to labos_app;

-- The last visit number given at each site on each day in IST. A visit's transaction locks its
-- site's row for the day, so two visits never share a number, and one that rolls back frees it.
create table orders.visit_counter (
  tenant_id  uuid not null,
  site_id    uuid not null,
  day        date not null,
  last_value integer not null,
  constraint visit_counter_pkey primary key (tenant_id, site_id, day),
  constraint visit_counter_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint visit_counter_positive check (last_value > 0)
);

select platform.enable_tenant_isolation('orders.visit_counter');
grant update on orders.visit_counter to labos_app;

create table orders.visit (
  id                       uuid primary key,
  tenant_id                uuid not null references platform.tenant (id),
  site_id                  uuid not null,
  -- What the desk calls out: the site's code, the day in IST and the visit of the day (guide §6.4).
  number                   text not null,
  patient_id               uuid not null,
  priority                 text not null,
  -- Who the patient was at the visit, which ranges and the report use (guide §22.11).
  patient_number           text not null,
  patient_name             text not null,
  patient_sex              text not null,
  patient_birth_date       date not null,
  patient_birth_approximate boolean not null,
  -- As the desk recorded it at the visit; null when it wasn't asked.
  patient_pregnant         boolean,
  created_at               timestamptz not null,
  created_by               uuid,
  constraint visit_tenant_id_key unique (tenant_id, id),
  constraint visit_number_key unique (tenant_id, number),
  constraint visit_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint visit_number_format check (number ~ '^[A-Z][A-Z0-9]{1,5}-[0-9]{6}-[0-9]{4,}$'),
  constraint visit_priority_known check (priority in ('routine', 'urgent')),
  constraint visit_patient_sex_known check (patient_sex in ('female', 'male', 'other'))
);

select platform.enable_tenant_isolation('orders.visit');

create index visit_patient_idx on orders.visit (tenant_id, patient_id, created_at desc);

create table orders.order_item (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  visit_id        uuid not null,
  -- The item's place on the visit, from 1, in the order the desk added the tests.
  line            smallint not null,
  test_id         uuid not null,
  test_version_id uuid not null,
  test_code       text not null,
  test_name       text not null,
  amount_paise    bigint not null,
  -- Plan §3.2: ordered, then in process, resulted, technically validated, authorised, released
  -- and delivered; or cancelled; or sent out and its result received.
  status          text not null,
  created_at      timestamptz not null,
  constraint order_item_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint order_item_line_key unique (visit_id, line),
  constraint order_item_test_once unique (visit_id, test_id),
  constraint order_item_line_positive check (line > 0),
  constraint order_item_amount check (amount_paise between 0 and 100000000),
  constraint order_item_status_known check (status in (
    'ordered', 'in_process', 'resulted', 'technically_validated', 'authorised', 'released',
    'delivered', 'cancelled', 'sent_out', 'result_received'
  ))
);

select platform.enable_tenant_isolation('orders.order_item');
