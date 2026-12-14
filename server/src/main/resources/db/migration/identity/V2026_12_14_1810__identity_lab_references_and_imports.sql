-- The lab's own patient IDs, and patients imported from its LIS (ADR-036).
--
-- A lab reference is the patient's ID in the lab's own LIS, or the system it used before Lab OS.
-- It is kept in capitals, so the desk finds it in any letter case; no two of a lab's patients have
-- the same one, and it never changes once set.

-- Each import of patients from the lab's LIS, with what it did. A patient it added points to it.
create table identity.patient_import (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  row_count   integer not null,
  added       integer not null,
  known       integer not null,
  imported_at timestamptz not null,
  imported_by uuid,
  constraint patient_import_tenant_id_key unique (tenant_id, id),
  constraint patient_import_counts check (added >= 0 and known >= 0 and added + known = row_count)
);
select platform.enable_tenant_isolation('identity.patient_import');

alter table identity.patient
  add column lab_reference text,
  add column import_id     uuid,
  add constraint patient_lab_reference_key unique (tenant_id, lab_reference),
  add constraint patient_lab_reference_format check (lab_reference ~ '^[A-Z0-9][A-Z0-9/._-]{0,39}$'),
  add constraint patient_import_fk foreign key (tenant_id, import_id) references identity.patient_import (tenant_id, id),
  add constraint patient_import_has_lab_reference check (import_id is null or lab_reference is not null);

create function identity.patient_lab_reference_sets_once() returns trigger
  language plpgsql
  as $$
begin
  if old.lab_reference is not null and new.lab_reference is distinct from old.lab_reference then
    raise exception 'patient % has a lab reference already', old.id using errcode = 'check_violation';
  end if;
  if new.import_id is distinct from old.import_id then
    raise exception 'patient % keeps the import that added it', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger patient_lab_reference_sets_once
  before update on identity.patient
  for each row execute function identity.patient_lab_reference_sets_once();
