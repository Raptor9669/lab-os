-- Packages on a bill (REQ-BILL-007, ADR-052, guide §22.12).
--
-- A bill copies each package of its visit at its price; the package's tests are bill lines that
-- name their package and carry no price of their own. The bill's total is both together.

create table billing.bill_package (
  tenant_id    uuid not null,
  bill_id      uuid not null,
  -- The package's place among the visit's packages, from 1.
  line         smallint not null,
  package_code text not null,
  package_name text not null,
  amount_paise bigint not null,
  constraint bill_package_pkey primary key (bill_id, line),
  constraint bill_package_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint bill_package_positive check (line > 0),
  constraint bill_package_amount check (amount_paise between 0 and 100000000)
);

select platform.enable_tenant_isolation('billing.bill_package');

alter table billing.bill_line
  add column package_line smallint,
  alter column amount_paise drop not null,
  add constraint bill_line_package_fk foreign key (bill_id, package_line) references billing.bill_package (bill_id, line),
  add constraint bill_line_priced_once check ((package_line is null) = (amount_paise is not null));
