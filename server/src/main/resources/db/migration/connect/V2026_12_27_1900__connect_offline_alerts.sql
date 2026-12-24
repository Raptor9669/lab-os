-- Offline alerts (REQ-CONN-012, ADR-121, guide §11.2): who at the lab hears when a site's Lab Connect
-- PC stays offline during the site's working hours, and each alert sent.

create table connect.offline_alert_setting (
  site_id    uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  -- Null, with the hours, once the lab turned the site's alerts off.
  email      text,
  -- The days the site opens on, Monday 1 to Sunday 7, and its hours in IST. Closing at or before the
  -- opening time is on the next day, so the same time twice is open all day.
  days       smallint[],
  opens_at   time,
  closes_at  time,
  updated_at timestamptz not null,
  updated_by uuid not null,
  constraint offline_alert_setting_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint offline_alert_setting_user_fk foreign key (tenant_id, updated_by) references platform.app_user (tenant_id, id),
  constraint offline_alert_setting_whole check (num_nulls(email, days, opens_at, closes_at) in (0, 4)),
  constraint offline_alert_setting_email check (char_length(email) between 3 and 254 and position('@' in email) > 1),
  constraint offline_alert_setting_days check (
    cardinality(days) between 1 and 7 and days <@ array[1, 2, 3, 4, 5, 6, 7]::smallint[]
  )
);

select platform.enable_tenant_isolation('connect.offline_alert_setting');
grant update (email, days, opens_at, closes_at, updated_at, updated_by) on connect.offline_alert_setting to labos_app;

-- One alert for each time a device goes quiet, which its last heartbeat identifies.
create table connect.device_offline_alert (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  device_id    uuid not null,
  last_seen_at timestamptz not null,
  alerted_at   timestamptz not null,
  -- The email, in the integration module's outbound messages.
  message_id   uuid not null,
  constraint device_offline_alert_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint device_offline_alert_once unique (tenant_id, device_id, last_seen_at),
  constraint device_offline_alert_dates check (alerted_at > last_seen_at)
);

select platform.enable_tenant_isolation('connect.device_offline_alert');
