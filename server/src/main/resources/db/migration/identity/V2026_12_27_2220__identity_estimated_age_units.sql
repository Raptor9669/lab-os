-- An age given in months or days is known far more closely than one in years, and an infant's ranges
-- change within weeks (REQ-RSLT-029, ADR-128). What was recorded until now as estimated may have been
-- any of them, and stays the widest: an age in years.
alter table identity.patient
  drop constraint patient_birth_date_precision_known,
  add constraint patient_birth_date_precision_known
    check (birth_date_precision in ('exact', 'year', 'estimated', 'estimated-months', 'estimated-days'));

alter table identity.patient_correction
  drop constraint patient_correction_precision_known,
  add constraint patient_correction_precision_known
    check (previous_birth_date_precision in ('exact', 'year', 'estimated', 'estimated-months', 'estimated-days'));
