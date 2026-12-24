-- When a test's sample is taken, for a test where it matters, such as fasting or two hours after a
-- meal (REQ-CATL-018, ADR-130). Part of the version, so the pathologist approves it. Null: any time.
alter table catalog.test_version
  add column collection_moment  text,
  add column collection_minutes integer,
  add constraint test_version_collection_moment_known
    check (collection_moment in ('fasting', 'before-dose', 'after-meal', 'after-dose')),
  add constraint test_version_collection_minutes check (
    (collection_minutes is not null) = (coalesce(collection_moment, '') in ('after-meal', 'after-dose'))
    and (collection_minutes is null or collection_minutes between 1 and 1440)
  );
