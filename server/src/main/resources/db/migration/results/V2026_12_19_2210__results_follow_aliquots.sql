-- A test poured into an aliquot moves to the aliquot's sample (ADR-065): its result then names
-- the tube that holds it, and when that tube was accepted.
grant update (specimen_id, sample_id, accepted_at) on results.test_result to labos_app;
