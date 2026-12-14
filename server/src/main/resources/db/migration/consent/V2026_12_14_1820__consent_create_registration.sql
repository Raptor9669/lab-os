-- The lab's registrations, as consent hears of them (REQ-CONS-011): each patient identity
-- registered, and when, from its PatientRegistered event. The coverage report compares them with
-- the captures. Patients imported from a lab's LIS publish no such event (ADR-036), so a lab's
-- history never counts as registrations without consent.
--
-- An event comes at least once, so a patient is recorded once, at the time of their registration.

create table consent.registration (
  tenant_id       uuid not null references platform.tenant (id),
  patient_id      uuid not null,
  registered_at   timestamptz not null,
  -- The day in India, which the report counts by.
  registered_on   date not null,
  retention_class text not null,
  retain_until    date,
  constraint registration_pkey primary key (tenant_id, patient_id)
);
select platform.enable_tenant_isolation('consent.registration');

create index registration_day_idx on consent.registration (tenant_id, registered_on);
create index registration_latest_idx on consent.registration (tenant_id, registered_at desc, patient_id desc);
