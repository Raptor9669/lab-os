-- A visit's referring doctor (ADR-057, REQ-ORDR-006): the practitioner the desk named, held by ID in
-- identity's index, with their name and qualification as they were when the visit was made.

alter table orders.visit
  add column referring_practitioner_id uuid,
  add column referring_name            text,
  add column referring_qualification   text,
  add constraint visit_referring_named check ((referring_practitioner_id is null) = (referring_name is null)),
  add constraint visit_referring_qualification_only_with_name
    check (referring_qualification is null or referring_name is not null);
