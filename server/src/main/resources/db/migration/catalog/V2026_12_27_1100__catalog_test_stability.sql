-- How long a test's sample keeps from collection to receipt, at room temperature, in the fridge
-- (2-8 C) and frozen (plan §3.3, ADR-111), with the source. Part of the version, so the pathologist
-- approves it and it never changes after. A temperature without hours is one the sample isn't sent
-- at; a version with no hours at all, as every version approved before, isn't checked.
alter table catalog.test_version
  add column stability_room_hours   integer,
  add column stability_fridge_hours integer,
  add column stability_frozen_hours integer,
  add column stability_source       text,
  add constraint test_version_stability_hours check (
    (stability_room_hours is null or stability_room_hours between 1 and 8760)
    and (stability_fridge_hours is null or stability_fridge_hours between 1 and 8760)
    and (stability_frozen_hours is null or stability_frozen_hours between 1 and 8760)
  ),
  add constraint test_version_stability_source check (
    (stability_source is not null)
      = (coalesce(stability_room_hours, stability_fridge_hours, stability_frozen_hours) is not null)
    and (stability_source is null or char_length(stability_source) between 1 and 200)
  );
