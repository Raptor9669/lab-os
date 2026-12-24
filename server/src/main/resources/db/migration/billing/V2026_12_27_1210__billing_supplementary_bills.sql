-- Bills for tests added to a visit after it was billed (REQ-BILL-017, ADR-112): a bill never changes,
-- so they get one of their own.
alter table billing.bill
  -- The visit's first bill, its second, and so on.
  add column visit_bill smallint not null default 1,
  drop constraint bill_visit_key,
  add constraint bill_visit_key unique (tenant_id, visit_id, visit_bill),
  add constraint bill_visit_bill_check check (visit_bill > 0);
