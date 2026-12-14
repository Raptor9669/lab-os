-- The consent schema: the lab's DPDP notices, and later consent by purpose, withdrawal, rights
-- requests, the breach register and records of processing (implementation guide §22.8).

create schema consent;
grant usage on schema consent to labos_app;

-- Read, insert and update only. Notice templates and published notice versions are never changed,
-- which their own migration enforces.
alter default privileges for role labos_owner in schema consent
  grant select, insert, update on tables to labos_app;
