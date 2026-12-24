-- After a QC failure (REQ-QUAL-015, REQ-QUAL-016, ADR-126): the corrective action is recorded while the
-- violation is open, may start the rules that look at earlier runs afresh, and resolving it says what
-- was found of the results released since the last good run.

alter table quality.qc_violation
  add column action_recorded_at timestamptz,
  add column action_recorded_by uuid,
  add column counts_afresh      boolean,
  add column results_review     text;

-- Until now the action was recorded as the violation was resolved, and nothing started afresh.
update quality.qc_violation
   set action_recorded_at = resolved_at, action_recorded_by = resolved_by, counts_afresh = false
 where resolved_at is not null;

alter table quality.qc_violation
  drop constraint qc_violation_resolved,
  add constraint qc_violation_action check (
    (corrective_action is null and action_recorded_at is null and action_recorded_by is null and counts_afresh is null)
    or (length(corrective_action) between 1 and 2000 and action_recorded_at >= raised_at
      and action_recorded_by is not null and counts_afresh is not null)
  ),
  add constraint qc_violation_resolved check (
    (resolved_at is null and resolved_by is null and resolving_run_id is null and results_review is null)
    or (resolved_at >= action_recorded_at and resolved_by is not null and resolving_run_id is not null)
  ),
  add constraint qc_violation_results_review_check check (length(results_review) between 1 and 2000);

grant update (action_recorded_at, action_recorded_by, counts_afresh, results_review) on quality.qc_violation to labos_app;

create index qc_violation_afresh_idx on quality.qc_violation (tenant_id, analyzer_id, test_id, action_recorded_at)
  where counts_afresh;
