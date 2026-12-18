-- The doctor's copy of a report (plan §3.5, ADR-080): a delivery to the referring doctor names them,
-- by their ID in identity's index, and says whose number it went to.
alter table reporting.delivery
  add column practitioner_id uuid,
  add constraint delivery_practitioner_check check (practitioner_id is null or relationship = 'referring-doctor');
