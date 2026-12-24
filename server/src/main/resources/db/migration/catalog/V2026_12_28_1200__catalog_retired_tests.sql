-- A test the lab stops doing is retired (REQ-CATL-020, ADR-148): it can't be ordered any more, keeps its code and
-- every version, and can be brought back. What was ordered before is finished as before.
alter table catalog.test
  add column retired_at timestamptz,
  add column retired_by uuid,
  add constraint test_retired check (retired_by is null or retired_at is not null);
