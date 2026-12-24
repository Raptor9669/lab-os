-- A value an analyzer sent without a unit, which no approved mapping vouches for, is compared with
-- nothing (REQ-RSLT-030, ADR-127): it is flagged so, where it was flagged as if in the test's unit.
alter table results.result_revision
  drop constraint result_revision_flag_check,
  add constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric', 'unit-mismatch',
      'unit-missing', 'abnormal', 'not-in-list')
  ),
  drop constraint result_revision_flagged,
  add constraint result_revision_flagged check (
    (unit is not null and flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric',
      'unit-mismatch', 'unit-missing'))
    or (unit is null and (flag is null or flag in ('normal', 'abnormal', 'not-in-list')))
  );

-- The tests the TAT board lists: a cancelled test, or one whose sample was rejected, is nobody's work.
drop index results.test_result_open_idx;
create index test_result_open_idx on results.test_result (tenant_id, site_id, received_at)
  where status in ('in-process', 'to-validate');
