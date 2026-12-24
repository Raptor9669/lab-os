-- What was paid on a visit's cancelled bill follows the visit when it moves to the right patient (ADR-141).
grant update (patient_id, patient_number, patient_name) on billing.advance to labos_app;
