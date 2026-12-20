-- A corrected sex or birth date (ADR-103). A test not yet validated is read against the corrected
-- details at once; a validated one says its values were read against the earlier details, until
-- it is reopened and read again.
alter table results.test_result add column patient_corrected boolean not null default false;
grant update (patient_sex, age_days, patient_corrected) on results.test_result to labos_app;

-- The same value, read again against the corrected details, is a revision of its own: an
-- analyzer's value then has two revisions of one instrument result.
alter table results.result_revision
  add column reassessed boolean not null default false,
  add constraint result_revision_reassessed check (not reassessed or number > 1);

drop index results.result_revision_instrument_result_key;
create unique index result_revision_instrument_result_key on results.result_revision (tenant_id, instrument_result_id)
  where instrument_result_id is not null and not reassessed;
