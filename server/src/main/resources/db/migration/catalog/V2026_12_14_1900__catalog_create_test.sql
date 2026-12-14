-- The lab's tests and their versions (REQ-CATL-004, REQ-CATL-005, ADR-037).
--
-- A test is what the desk orders, the bill charges and the report shows as one section, such as
-- a CBC. Its code never changes; everything else is in its numbered versions. A test has at most
-- one open version, a draft, which the pathologist approves or rejects. An approved version never
-- changes: results will point at it. Its parameters, each a base test with its decimals and
-- reference ranges, are a JSON array on the version, so they are approved and kept with it.
--
-- The test's version is the optimistic lock for everything about it: starting, saving and
-- reviewing a draft each move it on, so a change based on what the test was is refused.

create table catalog.test (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  code       text not null,
  version    integer not null,
  created_at timestamptz not null,
  created_by uuid,
  updated_at timestamptz not null,
  updated_by uuid,
  constraint test_tenant_id_key unique (tenant_id, id),
  constraint test_code_key unique (tenant_id, code),
  constraint test_code_format check (code ~ '^[A-Z0-9][A-Z0-9-]{0,15}$'),
  constraint test_positive_version check (version > 0)
);

create function catalog.test_code_never_changes() returns trigger
  language plpgsql
  as $$
begin
  if new.code <> old.code then
    raise exception 'test % keeps its code', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger test_code_never_changes
  before update on catalog.test
  for each row execute function catalog.test_code_never_changes();

select platform.enable_tenant_isolation('catalog.test');

create table catalog.test_version (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  test_id           uuid not null,
  number            integer not null,
  status            text not null,
  name              text not null,
  method            text,
  tube              text not null,
  tat_routine_hours integer not null,
  tat_urgent_hours  integer,
  preparation       text,
  parameters        jsonb not null,
  created_at        timestamptz not null,
  created_by        uuid,
  updated_at        timestamptz not null,
  updated_by        uuid,
  reviewed_at       timestamptz,
  reviewed_by       uuid,
  review_note       text,
  constraint test_version_tenant_id_key unique (tenant_id, id),
  constraint test_version_number_key unique (tenant_id, test_id, number),
  constraint test_version_test_fk foreign key (tenant_id, test_id) references catalog.test (tenant_id, id),
  constraint test_version_number_positive check (number > 0),
  constraint test_version_status_known check (status in ('draft', 'rejected', 'approved')),
  constraint test_version_name_length check (char_length(name) between 1 and 100),
  constraint test_version_method_length check (method is null or char_length(method) between 1 and 100),
  constraint test_version_tube_known
    check (tube in ('edta', 'serum', 'fluoride', 'citrate', 'heparin', 'urine', 'stool', 'other')),
  constraint test_version_turnaround
    check (tat_routine_hours between 1 and 720 and (tat_urgent_hours is null or tat_urgent_hours between 1 and tat_routine_hours)),
  constraint test_version_preparation_length check (preparation is null or char_length(preparation) between 1 and 500),
  constraint test_version_parameters_list
    check (jsonb_typeof(parameters) = 'array' and jsonb_array_length(parameters) between 1 and 60),
  -- A draft has no review yet; an approval or a rejection names the pathologist, and a rejection its reason.
  constraint test_version_review check ((status = 'draft') = (reviewed_at is null and reviewed_by is null)),
  constraint test_version_rejection_reason check (status <> 'rejected' or review_note is not null),
  constraint test_version_review_note_length check (review_note is null or char_length(review_note) between 1 and 500)
);

select platform.enable_tenant_isolation('catalog.test_version');

-- At most one open version, a draft or a rejected draft, per test.
create unique index test_version_open_idx on catalog.test_version (tenant_id, test_id) where status <> 'approved';
-- The active version is the latest approved one.
create index test_version_approved_idx on catalog.test_version (tenant_id, test_id, number desc) where status = 'approved';

create function catalog.test_version_approved_never_changes() returns trigger
  language plpgsql
  as $$
begin
  if old.status = 'approved' then
    raise exception 'test version % is approved, and never changes', old.id using errcode = 'check_violation';
  end if;
  if new.test_id <> old.test_id or new.number <> old.number then
    raise exception 'test version % keeps its test and number', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger test_version_approved_never_changes
  before update on catalog.test_version
  for each row execute function catalog.test_version_approved_never_changes();
