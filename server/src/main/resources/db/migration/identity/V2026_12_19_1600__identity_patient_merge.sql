-- Patient merges (ADR-059, REQ-IDEN-012): a duplicate record is marked merged into the record kept,
-- and nothing else changes, so undoing the merge is exact.

alter table identity.patient
  add column merged_into uuid,
  add constraint patient_merged_into_fk foreign key (tenant_id, merged_into) references identity.patient (tenant_id, id),
  add constraint patient_never_merged_into_itself check (merged_into is null or merged_into <> id);

create index patient_merged_into_idx on identity.patient (tenant_id, merged_into) where merged_into is not null;

-- Each merge, and its undoing. A record is merged by at most one merge at a time.
create table identity.patient_merge (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  kept_patient_id   uuid not null,
  merged_patient_id uuid not null,
  reason            text not null,
  merged_at         timestamptz not null,
  merged_by         uuid,
  undone_at         timestamptz,
  undone_by         uuid,
  undo_reason       text,
  constraint patient_merge_tenant_id_key unique (tenant_id, id),
  constraint patient_merge_kept_fk foreign key (tenant_id, kept_patient_id) references identity.patient (tenant_id, id),
  constraint patient_merge_merged_fk foreign key (tenant_id, merged_patient_id) references identity.patient (tenant_id, id),
  constraint patient_merge_two_records check (kept_patient_id <> merged_patient_id),
  constraint patient_merge_reason_length check (char_length(reason) between 1 and 500),
  constraint patient_merge_undone_whole check (
    (undone_at is null and undo_reason is null and undone_by is null)
    or (undone_at is not null and undo_reason is not null and char_length(undo_reason) between 1 and 500)
  ),
  constraint patient_merge_undone_after check (undone_at is null or undone_at >= merged_at)
);
select platform.enable_tenant_isolation('identity.patient_merge');

create unique index patient_merge_one_current on identity.patient_merge (tenant_id, merged_patient_id) where undone_at is null;
create index patient_merge_kept_idx on identity.patient_merge (tenant_id, kept_patient_id, merged_at);
