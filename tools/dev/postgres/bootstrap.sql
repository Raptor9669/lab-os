-- Bootstrap for local, test and code-generation databases. Run once, as a superuser.
--
-- Production creates the same roles through infrastructure code, with generated passwords
-- (implementation guide §6.1 and §15). These passwords equal the role names and are for
-- throwaway databases only.
--
--   labos_owner  owns every schema and table, and runs the migrations
--   labos_app    the application; owns nothing, so row-level security applies to it
--   labos_retention  the retention engine's (ADR-115): the only role that may delete records whose
--                    period has ended. Nobody signs in as it. The application switches to it for one
--                    transaction, and holds none of its rights otherwise. Row-level security applies.
--
-- Running it again is safe, and adds the roles an older database lacks.

do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'labos_owner') then
    create role labos_owner login password 'labos_owner';
  end if;
  if not exists (select 1 from pg_roles where rolname = 'labos_app') then
    create role labos_app login password 'labos_app' nobypassrls;
  end if;
  if not exists (select 1 from pg_roles where rolname = 'labos_retention') then
    create role labos_retention nologin nobypassrls;
  end if;
  grant labos_retention to labos_app with inherit false, set true;

  execute format('alter database %I owner to labos_owner', current_database());
  execute format('revoke all on database %I from public', current_database());
  execute format('grant connect, temporary on database %I to labos_app', current_database());
end
$$;

revoke create on schema public from public;
