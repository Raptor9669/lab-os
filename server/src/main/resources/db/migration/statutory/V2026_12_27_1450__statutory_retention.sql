-- What the retention engine may delete of this module once its period has ended (ADR-115). The
-- application itself still deletes none of it: labos_retention is a role it takes for one transaction.
grant usage on schema statutory to labos_retention;
grant select, delete on
  statutory.waste_handover,
  statutory.waste_bag
  to labos_retention;
