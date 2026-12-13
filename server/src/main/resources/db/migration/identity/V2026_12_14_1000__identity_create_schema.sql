-- The identity schema: each lab's patient master index (implementation guide §22.7). Patients are
-- never linked across labs; row-level security keeps every lab's index apart.

create schema identity;
grant usage on schema identity to labos_app;

-- Read, insert and update only: clinical records are never hard-deleted (guide §6.2).
alter default privileges for role labos_owner in schema identity
  grant select, insert, update on tables to labos_app;
