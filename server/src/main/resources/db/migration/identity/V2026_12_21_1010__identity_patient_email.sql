-- The patient's own email address, for reports by email if they agree to it (implementation guide
-- §12.4, ADR-081): one address, in the form EmailAddresses accepts, its domain in lower case; null
-- until the desk gives it.
alter table identity.patient
  add column email text,
  add constraint patient_email_format check (
    char_length(email) <= 254
    and email ~ '^[A-Za-z0-9!#$%&''*+/=?^_`{|}~-]+(\.[A-Za-z0-9!#$%&''*+/=?^_`{|}~-]+)*@[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$'
  );
