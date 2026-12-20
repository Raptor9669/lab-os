-- A visit's row keeps the patient's details as the desk took them down that day, and is never
-- changed. When the lab corrects the patient's record (ADR-103), each of the patient's visits gets
-- a correction: the name, sex and birth date the visit goes by from then on. The latest is the
-- visit's; none means the visit goes by its own row.
create table orders.visit_patient_correction (
  id                        uuid primary key,
  tenant_id                 uuid not null references platform.tenant (id),
  visit_id                  uuid not null,
  patient_name              text not null,
  patient_sex               text not null,
  patient_birth_date        date not null,
  patient_birth_approximate boolean not null,
  corrected_at              timestamptz not null,
  constraint visit_patient_correction_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint visit_patient_correction_sex_known check (patient_sex in ('female', 'male', 'other'))
);
select platform.enable_tenant_isolation('orders.visit_patient_correction');

create index visit_patient_correction_visit_idx on orders.visit_patient_correction (tenant_id, visit_id, corrected_at desc, id desc);
