-- The lab's packages: named sets of its tests, ordered together at one price (REQ-CATL-007,
-- ADR-052, guide §22.9).
--
-- A package is commercial, not clinical: it changes no test, range or rule, so the lab admin keeps
-- it without the pathologist. Its tests are the lab's tests by ID, in the order the package lists
-- them; a visit copies the package and expands it into its tests' active versions, so a later
-- change here never changes a visit. A package is retired, never deleted, because visits name it.
-- Its version is the optimistic lock: every change moves it on.

create table catalog.package (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  code       text not null,
  name       text not null,
  test_ids   uuid[] not null,
  status     text not null,
  version    integer not null,
  created_at timestamptz not null,
  created_by uuid,
  updated_at timestamptz not null,
  updated_by uuid,
  constraint package_tenant_id_key unique (tenant_id, id),
  constraint package_code_key unique (tenant_id, code),
  constraint package_code_format check (code ~ '^[A-Z0-9][A-Z0-9-]{0,15}$'),
  constraint package_name_length check (char_length(name) between 1 and 80),
  constraint package_test_count check (cardinality(test_ids) between 2 and 30),
  constraint package_status_known check (status in ('active', 'retired')),
  constraint package_version check (version >= 0)
);

select platform.enable_tenant_isolation('catalog.package');

create function catalog.package_code_never_changes() returns trigger
  language plpgsql
  as $$
begin
  if new.code <> old.code then
    raise exception 'package % keeps its code', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger package_code_never_changes
  before update on catalog.package
  for each row execute function catalog.package_code_never_changes();
