-- Delta checks (implementation guide §22.16, ADR-070): each test result records its patient and its
-- test across versions, as the visit and the version give them when it is made; each revision keeps
-- the delta check made of it. Test results made before have neither, and are left out of checks.

alter table results.test_result
  add column patient_id uuid,
  add column test_id    uuid,
  add constraint test_result_patient_test check ((patient_id is null) = (test_id is null));

-- A patient's validated results of a test, latest first, which a new value is compared with.
create index test_result_patient_test_idx on results.test_result (tenant_id, patient_id, test_id, collected_at desc)
  where status = 'validated';

alter table results.result_revision
  add column delta_previous_value        numeric,
  add column delta_previous_result_id    uuid,
  add column delta_previous_collected_at timestamptz,
  add column delta_max_change            numeric,
  add column delta_max_percent           integer,
  add column delta_within_days           integer,
  add column delta_failed                boolean,
  add constraint result_revision_delta check (
    (delta_failed is null) = (delta_previous_value is null)
    and (delta_failed is null) = (delta_previous_result_id is null)
    and (delta_failed is null) = (delta_previous_collected_at is null)
    and (delta_failed is null) = (delta_within_days is null)
    and (delta_failed is null or delta_max_change is not null or delta_max_percent is not null)
  ),
  add constraint result_revision_delta_rule check (
    (delta_max_change is null or delta_max_change > 0)
    and (delta_max_percent is null or delta_max_percent between 1 and 1000)
    and (delta_within_days is null or delta_within_days between 1 and 365)
  );
