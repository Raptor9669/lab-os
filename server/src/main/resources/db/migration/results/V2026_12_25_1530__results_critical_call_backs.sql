-- An alert that asks for a call back (ADR-105): someone was told of a critical value, and the lab
-- then replaced it with one that isn't critical. `corrects` names the alert whose call it
-- corrects, which gets one call back at most.
alter table results.critical_alert
  add column corrects uuid,
  add constraint critical_alert_corrects_fk foreign key (tenant_id, corrects)
    references results.critical_alert (tenant_id, id),
  add constraint critical_alert_corrects_check check (corrects <> id);

create unique index critical_alert_corrects_key on results.critical_alert (tenant_id, corrects) where corrects is not null;
