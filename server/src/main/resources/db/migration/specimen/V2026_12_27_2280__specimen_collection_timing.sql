-- When a sample is to be taken, for one whose tests say (REQ-SPEC-020, ADR-130): a visit has a sample,
-- with a label, a sample ID and a collection time of its own, for each tube type at each timing. Null
-- for a sample taken at any time, as every one before this was.
alter table specimen.specimen
  add column collection_moment  text,
  add column collection_minutes integer,
  add constraint specimen_collection_moment_known
    check (collection_moment in ('fasting', 'before-dose', 'after-meal', 'after-dose')),
  add constraint specimen_collection_minutes check (
    (collection_minutes is not null) = (coalesce(collection_moment, '') in ('after-meal', 'after-dose'))
    and (collection_minutes is null or collection_minutes between 1 and 1440)
  );
