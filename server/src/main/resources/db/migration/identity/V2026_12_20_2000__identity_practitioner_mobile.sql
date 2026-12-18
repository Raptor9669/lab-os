-- A referring doctor's mobile number, for the doctor's copy of a report (plan §3.5, ADR-080):
-- ten digits starting 6 to 9, as patients' are; null until the desk gives it.
alter table identity.practitioner
  add column mobile text,
  add constraint practitioner_mobile_format check (mobile ~ '^[6-9][0-9]{9}$');

grant update (mobile) on identity.practitioner to labos_app;
