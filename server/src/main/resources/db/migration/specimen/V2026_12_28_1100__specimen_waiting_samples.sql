-- Specimen: the samples that wait for a step, for each site's daily review (plan §3.7, REQ-SPEC-021).
create index specimen_waiting_idx on specimen.specimen (tenant_id, site_id, status, labelled_at)
  where status in ('labelled', 'collected', 'in-transit', 'received');
