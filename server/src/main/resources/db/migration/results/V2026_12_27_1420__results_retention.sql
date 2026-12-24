-- What the retention engine may delete of this module once its period has ended (ADR-115). The
-- application itself still deletes none of it: labos_retention is a role it takes for one transaction.
grant usage on schema results to labos_retention;
grant select, delete on
  results.test_result,
  results.result,
  results.result_revision,
  results.critical_alert,
  results.critical_call,
  results.late_value,
  results.reflex_order,
  results.test_reopening,
  results.migrated_result
  to labos_retention;
