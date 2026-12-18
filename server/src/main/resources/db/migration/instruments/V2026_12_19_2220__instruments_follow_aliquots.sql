-- A test poured into an aliquot moves to the aliquot's entry in the order cache (ADR-065), so an
-- analyzer reading the aliquot's barcode is told to run it.
grant update (specimen_id) on instruments.accepted_test to labos_app;
