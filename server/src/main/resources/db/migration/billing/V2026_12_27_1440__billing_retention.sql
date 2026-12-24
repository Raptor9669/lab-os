-- What the retention engine may delete of this module once its period has ended (ADR-115). The
-- application itself still deletes none of it: labos_retention is a role it takes for one transaction.
grant usage on schema billing to labos_retention;
grant select, delete on
  billing.bill,
  billing.bill_line,
  billing.bill_package,
  billing.bill_due,
  billing.payment,
  billing.refund,
  billing.upi_request,
  billing.unmatched_payment,
  billing.discount
  to labos_retention;
