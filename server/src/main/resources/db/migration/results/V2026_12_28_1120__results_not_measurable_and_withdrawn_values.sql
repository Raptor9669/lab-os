-- A parameter that can't be measured says so, with why (REQ-RSLT-032), and values of another patient's sample are withdrawn
-- from the test (REQ-RSLT-033), both of ADR-144. A withdrawn value stays, marked, and is no longer the result's.
alter table results.result_revision
  add column not_measurable text,
  add column withdrawn_at timestamptz,
  add column withdrawn_by uuid,
  add column withdrawal_reason text,
  add constraint result_revision_not_measurable_check check (
    not_measurable in ('platelets-clumped', 'haemolysed', 'lipaemic', 'icteric', 'clotted', 'insufficient', 'interference', 'no-reading')
  ),
  add constraint result_revision_withdrawn check (num_nulls(withdrawn_at, withdrawn_by, withdrawal_reason) in (0, 3)),
  add constraint result_revision_withdrawal_reason_size check (char_length(withdrawal_reason) between 3 and 500),
  drop constraint result_revision_flag_check,
  add constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric', 'unit-mismatch',
      'unit-missing', 'abnormal', 'not-in-list', 'not-measurable')
  ),
  drop constraint result_revision_flagged,
  add constraint result_revision_flagged check (
    (unit is not null and flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric',
      'unit-mismatch', 'unit-missing', 'not-measurable'))
    or (unit is null and (flag is null or flag in ('normal', 'abnormal', 'not-in-list', 'not-measurable')))
  ),
  add constraint result_revision_not_measurable_flagged check ((not_measurable is null) = (flag is distinct from 'not-measurable'));
grant update (withdrawn_at, withdrawn_by, withdrawal_reason) on results.result_revision to labos_app;

create function results.result_revision_withdrawn_once() returns trigger
  language plpgsql
  as $$
begin
  if old.withdrawn_at is not null then
    raise exception 'revision % of result % was withdrawn, and stays as recorded', old.number, old.result_id
      using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger result_revision_withdrawn_once
  before update on results.result_revision
  for each row execute function results.result_revision_withdrawn_once();

-- An analyzer's value withdrawn from one test may be given to the sample it belongs to.
drop index results.result_revision_instrument_result_key;
create unique index result_revision_instrument_result_key on results.result_revision (tenant_id, instrument_result_id)
  where instrument_result_id is not null and not reassessed and withdrawn_at is null;
