-- How far the patient's pregnancy was when the sample was collected (ADR-110), which chooses a
-- range by trimester, as the sex and age do. 'unknown' is a pregnancy whose weeks nobody recorded.
-- No version had ranges by trimester before this, so no earlier result reads differently for one.
alter table results.test_result
  add column pregnancy text not null default 'none',
  add constraint test_result_pregnancy_known check (pregnancy in ('none', 'unknown', 'first', 'second', 'third'));
grant update (pregnancy) on results.test_result to labos_app;

-- A patient no one range applies to is still held to the tightest critical limits (ADR-104), which
-- are then kept without a range. This check refused such a value, so it could not be recorded.
alter table results.result_revision drop constraint result_revision_critical_range;
