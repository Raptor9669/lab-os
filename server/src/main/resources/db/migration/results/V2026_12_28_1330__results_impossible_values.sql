-- An analyzer's value beyond what the parameter can be in anyone is flagged impossible, and its test isn't validated until a
-- possible one replaces it (REQ-RSLT-038, ADR-160). Staff can't enter one.
alter table results.result_revision
  drop constraint result_revision_flag_check,
  add constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric', 'unit-mismatch',
      'unit-missing', 'abnormal', 'not-in-list', 'not-measurable', 'impossible')
  ),
  drop constraint result_revision_flagged,
  add constraint result_revision_flagged check (
    (unit is not null and flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric',
      'unit-mismatch', 'unit-missing', 'not-measurable', 'impossible'))
    or (unit is null and (flag is null or flag in ('normal', 'abnormal', 'not-in-list', 'not-measurable')))
  );
