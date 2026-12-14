-- The catalog schema: the India base catalogue, and each lab's mapping of its own tests onto it
-- (implementation guide §22.9).

create schema catalog;
grant usage on schema catalog to labos_app;

-- Read, insert and update only: a mapping's history is in the audit trail, and base tests are
-- never changed, which the base catalogue migration enforces.
alter default privileges for role labos_owner in schema catalog
  grant select, insert, update on tables to labos_app;
