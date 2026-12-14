-- Role codes in snake_case, as every API enum value is (ADR-024): front_desk, quality_manager and
-- lab_admin. The staff screens' contract is the first to carry them as an enum.
--
-- Grants keep what they say, only spelt the new way. Audit events already written keep the
-- spelling of their day: the audit trail is append-only.

alter table platform.role_grant drop constraint role_grant_role_format;

update platform.role_grant
   set role = replace(role, '-', '_')
 where role like '%-%';

alter table platform.role_grant add constraint role_grant_role_format check (role ~ '^[a-z][a-z_]*$');
