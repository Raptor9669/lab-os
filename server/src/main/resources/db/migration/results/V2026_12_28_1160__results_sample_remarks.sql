-- What was wrong with the sample a test was measured in, as the lab accepted it (ADR-145).

alter table results.test_result
  add column sample_remarks text[] not null default '{}';
