-- What the retention engine may delete of this module once its period has ended (ADR-115). The
-- application itself still deletes none of it: labos_retention is a role it takes for one transaction.
grant usage on schema reporting to labos_retention;
grant select, delete on
  reporting.report,
  reporting.report_version,
  reporting.report_version_model,
  reporting.outdated_version,
  reporting.delivery,
  reporting.delivery_code,
  reporting.report_print,
  reporting.co_signing,
  reporting.co_signature,
  reporting.sign_batch_item
  to labos_retention;
