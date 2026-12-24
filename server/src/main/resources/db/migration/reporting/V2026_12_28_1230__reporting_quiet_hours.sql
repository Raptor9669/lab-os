-- The hours in which a routine report doesn't go out on its own but waits for their end (ADR-151). None for a
-- lab until its admin sets them.
alter table reporting.delivery_settings
  add column quiet_from time,
  add column quiet_until time,
  add constraint delivery_settings_quiet_check check ((quiet_from is null) = (quiet_until is null) and quiet_from <> quiet_until);

grant update (quiet_from, quiet_until) on reporting.delivery_settings to labos_app;
