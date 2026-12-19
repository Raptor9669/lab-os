-- An unmatched result attaches by itself once back-entry registers its sample ID and the sample is
-- accepted (ADR-092): resolved by the system, so with no staff member. A dismissal is always a
-- staff member's.
alter table instruments.instrument_result
  drop constraint instrument_result_resolution,
  add constraint instrument_result_resolution check (
    (resolved_at is not null or resolved_by is null)
      and (outcome <> 'dismissed' or (resolved_at is not null and resolved_by is not null and resolution_note is not null))
      and (outcome <> 'unmatched' or resolved_at is null)
  );

-- The results waiting for a sample ID, found as its sample is accepted.
create index instrument_result_unmatched_sample_idx on instruments.instrument_result (tenant_id, sample_id) where outcome = 'unmatched';
