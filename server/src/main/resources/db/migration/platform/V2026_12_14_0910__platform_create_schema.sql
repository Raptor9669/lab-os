-- The platform schema and the tenancy helpers every module uses (implementation guide §6.1, §6.3).

create schema platform;
grant usage on schema platform to labos_app;

-- The application may read, insert and update; it may delete only where a later migration says
-- deleting is part of the design. That makes "no hard deletes" a database rule (guide §6.1).
alter default privileges for role labos_owner in schema platform
  grant select, insert, update on tables to labos_app;

-- The tenant of the current transaction, or NULL when none is set. The application sets it with
-- set_config('app.tenant_id', ?, true) at the start of every transaction. Once a pooled session
-- has used the setting, an unset value reads as '' rather than NULL, hence the nullif.
create function platform.current_tenant_id() returns uuid
  language sql
  stable
  parallel safe
as $$
  select nullif(current_setting('app.tenant_id', true), '')::uuid
$$;

revoke all on function platform.current_tenant_id() from public;
grant execute on function platform.current_tenant_id() to labos_app;

-- Turns on row-level security for a tenant table, with the one standard policy. Every module's
-- migrations call it for each table that has a tenant_id column; RlsCoverageTest checks that
-- none is missed. Only the owner may run it.
create function platform.enable_tenant_isolation(target regclass) returns void
  language plpgsql
as $$
begin
  execute format('alter table %s enable row level security', target);
  execute format(
    'create policy tenant_isolation on %s
       using (tenant_id = platform.current_tenant_id())
       with check (tenant_id = platform.current_tenant_id())',
    target);
end
$$;

revoke all on function platform.enable_tenant_isolation(regclass) from public;
