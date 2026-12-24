-- Finds what an analyzer measured since a time, for the results at risk after a QC failure (ADR-126).
create index result_revision_analyzer_idx on results.result_revision (tenant_id, analyzer_id, recorded_at)
  where source = 'analyzer';
