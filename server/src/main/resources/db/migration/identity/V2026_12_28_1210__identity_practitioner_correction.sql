-- The desk corrects a doctor's name, qualification or registration taken down wrong (REQ-IDEN-018, ADR-148); the words of
-- the corrected name are added to those name search finds them by.
grant update (
  full_name, name_script, name_latin, name_key, qualification, register_kind, register_state, registration_number, hpr_id
) on identity.practitioner to labos_app;
