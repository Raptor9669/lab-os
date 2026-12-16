-- Resolving the unmatched queue (REQ-INST-011, ADR-044): a result for an unknown sample ID is
-- assigned to the sample it belongs to, which matches it again, or dismissed with a reason. Its
-- exact text never changes; only its outcome, its match and who resolved it do.

alter table instruments.instrument_result
  add column resolved_at timestamptz,
  add column resolved_by uuid,
  add column resolution_note text,
  drop constraint instrument_result_outcome_check,
  add constraint instrument_result_outcome_check check (
    outcome in ('received', 'held', 'unmatched', 'unmapped', 'not-ordered', 'quality-control', 'dismissed')
  ),
  add constraint instrument_result_resolution check (
    (resolved_at is null) = (resolved_by is null)
      and (outcome <> 'dismissed' or (resolved_at is not null and resolution_note is not null))
      and (outcome <> 'unmatched' or resolved_at is null)
  ),
  add constraint instrument_result_resolution_note_check check (length(resolution_note) between 1 and 500);

grant update (outcome, mapping_id, specimen_id, order_item_id, test_version_id, parameter_code, resolved_at, resolved_by, resolution_note)
  on instruments.instrument_result to labos_app;
