-- What a value is read against when the patient's age or the value's unit isn't known for certain.

-- The youngest and oldest the patient may have been when the sample was collected (REQ-RSLT-029,
-- ADR-128), the same as age_days for a birth date they knew. Tests read before this were read
-- against age_days alone, and say so.
alter table results.test_result
  add column age_days_from integer,
  add column age_days_to   integer;

update results.test_result set age_days_from = age_days, age_days_to = age_days;

alter table results.test_result
  alter column age_days_from set not null,
  alter column age_days_to set not null,
  add constraint test_result_age_between check (age_days_from >= 0 and age_days between age_days_from and age_days_to);

grant update (age_days_from, age_days_to) on results.test_result to labos_app;

-- The unit the lab's approved mapping says an analyzer's values without one are in (REQ-RSLT-030, ADR-127).
alter table results.result_revision
  add column analyzer_assumed_unit text,
  add constraint result_revision_assumed_unit check (analyzer_assumed_unit is null or analyzer_units is not null);
