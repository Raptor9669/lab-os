-- The integration schema: the messages Lab OS sends through outside services, and later each lab's
-- provider accounts and the webhook inbox (implementation guide §22.5).

create schema integration;
grant usage on schema integration to labos_app;

-- Read, insert and update only: a message's status changes as it is delivered.
alter default privileges for role labos_owner in schema integration
  grant select, insert, update on tables to labos_app;
