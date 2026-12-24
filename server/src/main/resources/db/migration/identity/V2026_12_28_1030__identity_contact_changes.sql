-- Changes to a patient's mobile numbers (ADR-140, REQ-IDEN-017): each one keeps the numbers the
-- record had before it, in order, with whose each was and the reason. The email address isn't kept:
-- giving or taking it away needs no reason (ADR-081).
create table identity.patient_contact_change (
  id                     uuid primary key,
  tenant_id              uuid not null references platform.tenant (id),
  patient_id             uuid not null,
  previous_mobiles       text[] not null,
  previous_relationships text[] not null,
  reason                 text not null,
  changed_at             timestamptz not null,
  changed_by             uuid,
  constraint patient_contact_change_patient_fk foreign key (tenant_id, patient_id) references identity.patient (tenant_id, id),
  constraint patient_contact_change_whole check (cardinality(previous_mobiles) = cardinality(previous_relationships)),
  constraint patient_contact_change_reason_length check (char_length(reason) between 1 and 500)
);
select platform.enable_tenant_isolation('identity.patient_contact_change');

create index patient_contact_change_patient_idx on identity.patient_contact_change (tenant_id, patient_id, changed_at);

revoke update on identity.patient_contact_change from labos_app;

-- A number no longer the patient's is marked, never deleted (guide §6.1): nothing reads it from then on.
alter table identity.patient_contact
  add column removed_at timestamptz,
  drop constraint patient_contact_position_key;
create unique index patient_contact_position_key on identity.patient_contact (tenant_id, patient_id, position)
  where removed_at is null;
drop index identity.patient_contact_mobile_idx;
create index patient_contact_mobile_idx on identity.patient_contact (tenant_id, mobile) where removed_at is null;
grant update (removed_at) on identity.patient_contact to labos_app;
