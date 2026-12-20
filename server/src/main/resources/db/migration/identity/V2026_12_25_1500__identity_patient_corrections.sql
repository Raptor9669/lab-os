-- Corrections to who a patient is (ADR-103, REQ-IDEN-014): each one keeps the name, sex and birth
-- date the record had before it, with the reason, so the record's history is never lost.
create table identity.patient_correction (
  id                            uuid primary key,
  tenant_id                     uuid not null references platform.tenant (id),
  patient_id                    uuid not null,
  previous_full_name            text not null,
  previous_sex                  text not null,
  previous_birth_date           date not null,
  previous_birth_date_precision text not null,
  reason                        text not null,
  corrected_at                  timestamptz not null,
  corrected_by                  uuid,
  constraint patient_correction_patient_fk foreign key (tenant_id, patient_id) references identity.patient (tenant_id, id),
  constraint patient_correction_sex_known check (previous_sex in ('female', 'male', 'other')),
  constraint patient_correction_precision_known check (previous_birth_date_precision in ('exact', 'year', 'estimated')),
  constraint patient_correction_reason_length check (char_length(reason) between 1 and 500)
);
select platform.enable_tenant_isolation('identity.patient_correction');

create index patient_correction_patient_idx on identity.patient_correction (tenant_id, patient_id, corrected_at);
