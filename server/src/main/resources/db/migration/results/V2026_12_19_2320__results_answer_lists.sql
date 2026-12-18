-- Answer lists and narratives (ADR-067): a value of an answer list is flagged normal, abnormal or
-- not in the list though it has no unit, and a narrative runs to 2,000 characters.

alter table results.result_revision
  drop constraint result_revision_value_check,
  add constraint result_revision_value_check
    check (length(value) between 1 and 2000 and length(reported_value) between 1 and 2000),
  drop constraint result_revision_flag_check,
  add constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'no-range', 'not-numeric', 'unit-mismatch', 'abnormal', 'not-in-list')
  ),
  drop constraint result_revision_flagged,
  -- A value in a unit is compared with its range; one without is flagged only by its answer list.
  add constraint result_revision_flagged check (
    (unit is not null and flag in ('normal', 'low', 'high', 'no-range', 'not-numeric', 'unit-mismatch'))
    or (unit is null and (flag is null or flag in ('normal', 'abnormal', 'not-in-list')))
  );
