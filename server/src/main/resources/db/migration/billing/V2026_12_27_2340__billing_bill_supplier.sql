-- What a Bill of Supply says of the lab (REQ-BILL-019, ADR-135): the supplier's name, address and
-- GSTIN, the registration its state's law puts on bills, the service's accounting code and the lab's
-- own closing words. A bill copies them when it is issued, so it reads the same whatever changes later.

-- What a site's bills say besides, as the lab admin set it on their chartered accountant's advice.
create table billing.bill_wording (
  tenant_id uuid not null,
  site_id   uuid not null,
  -- The Services Accounting Code printed on the bill.
  sac_code  text,
  -- Printed at the bill's foot, such as who signs it.
  statement text,
  set_at    timestamptz not null,
  set_by    uuid,
  constraint bill_wording_pkey primary key (tenant_id, site_id),
  constraint bill_wording_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint bill_wording_sac_format check (sac_code ~ '^99[0-9]{2,4}$'),
  constraint bill_wording_statement_length check (char_length(statement) between 1 and 300)
);

select platform.enable_tenant_isolation('billing.bill_wording');
grant update (sac_code, statement, set_at, set_by) on billing.bill_wording to labos_app;

-- Null on the bills issued before today, which named only the lab.
alter table billing.bill
  add column supplier_name                text,
  add column supplier_address             text,
  add column supplier_gstin               text,
  add column supplier_registration_label  text,
  add column supplier_registration_number text,
  add column sac_code                     text,
  add column statement                    text,
  add constraint bill_supplier_named check (
    supplier_name is not null
    or num_nonnulls(supplier_address, supplier_gstin, supplier_registration_label, sac_code, statement) = 0
  ),
  add constraint bill_supplier_registration check (
    (supplier_registration_label is null) = (supplier_registration_number is null)
  );
