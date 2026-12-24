-- The parent or lawful guardian who chose for a patient who may be under 18, or who has a guardian
-- (REQ-CONS-013, ADR-132). Whose number the code went to is on the capture's mobile check. Null: the
-- patient chose, or the capture is from before guardians were named.
alter table consent.capture
  add column guardian_name text,
  add constraint capture_guardian_name_size check (length(guardian_name) between 1 and 100);
