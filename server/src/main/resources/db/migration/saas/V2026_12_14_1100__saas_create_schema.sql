-- The saas schema: the plans, and each lab's subscription and the overrides on it
-- (implementation guide §22.4, ADR-008).

create schema saas;
grant usage on schema saas to labos_app;

-- Read, insert and update only: a subscription change is a new row, and a replaced one is
-- cancelled, never deleted, so the history stays for the audit trail.
alter default privileges for role labos_owner in schema saas
  grant select, insert, update on tables to labos_app;
