-- Two safeguards on a report's link (guide §10.6).
--
-- `locks`: how often the link has locked since it last opened. An hour's lock alone left five
-- guesses at the date of birth every hour for as long as the link lives; the third lock closes the
-- link for good, and the lab sends the report again.
--
-- `withdrawn_at`, `withdrawn_by`: the lab withdrew the link, say because it went to a wrong
-- number. It opens nothing from then on.
alter table reporting.delivery
  add column locks integer not null default 0,
  add column withdrawn_at timestamptz,
  add column withdrawn_by uuid,
  add constraint delivery_locks_check check (locks between 0 and 3),
  add constraint delivery_withdrawn_check check ((withdrawn_at is null) = (withdrawn_by is null));

grant update (locks, withdrawn_at, withdrawn_by) on reporting.delivery to labos_app;
