-- The lab's panels: tests reported together under one heading (REQ-CATL-015, ADR-113, guide §22.9).
--
-- A panel changes no test, range or price: it adds its tests at the desk and heads them on the
-- report. Its tests are the lab's tests by ID, in the order it lists them. A visit copies the panel's
-- code and name, so a later change here never changes a visit. A panel is retired, never deleted.
-- Its version is the optimistic lock: every change moves it on.

create table catalog.panel (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  code       text not null,
  -- The heading its tests are reported under.
  name       text not null,
  test_ids   uuid[] not null,
  status     text not null,
  version    integer not null,
  created_at timestamptz not null,
  created_by uuid,
  updated_at timestamptz not null,
  updated_by uuid,
  constraint panel_tenant_id_key unique (tenant_id, id),
  constraint panel_code_key unique (tenant_id, code),
  constraint panel_code_format check (code ~ '^[A-Z0-9][A-Z0-9-]{0,15}$'),
  constraint panel_name_length check (char_length(name) between 1 and 80),
  constraint panel_test_count check (cardinality(test_ids) between 2 and 30),
  constraint panel_status_known check (status in ('active', 'retired')),
  constraint panel_version check (version >= 0)
);

select platform.enable_tenant_isolation('catalog.panel');

create function catalog.panel_code_never_changes() returns trigger
  language plpgsql
  as $$
begin
  if new.code <> old.code then
    raise exception 'panel % keeps its code', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger panel_code_never_changes
  before update on catalog.panel
  for each row execute function catalog.panel_code_never_changes();
