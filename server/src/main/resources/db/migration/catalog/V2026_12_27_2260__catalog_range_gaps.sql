-- Why it is right that a version has no range for someone, as the pathologist said on approving it
-- (REQ-CATL-017, ADR-129). Null for a version whose ranges cover everyone, one still open, and one
-- approved before this was asked.
alter table catalog.test_version
  add column range_gaps_reason text,
  add constraint test_version_range_gaps_reason check (
    range_gaps_reason is null or (status = 'approved' and char_length(range_gaps_reason) between 1 and 500)
  );
