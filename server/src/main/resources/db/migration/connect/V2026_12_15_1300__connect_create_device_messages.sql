-- Messages other modules queue for a device, such as the analyzers it reaches and their
-- order-cache entries (ADR-043). Each is sent like a print job: once the transaction that queued
-- it commits, at hello and on the sweep, again until the device acknowledges it, and no longer
-- once it expires. A message with a key supersedes a waiting one with the same key. The payload
-- is cleared once the message is done with.
create table connect.device_message (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  device_id    uuid not null,
  type         text not null,
  payload      text,
  key          text,
  status       text not null,
  attempts     integer not null default 0,
  created_at   timestamptz not null,
  expires_at   timestamptz not null,
  -- When it was last sent to the device.
  sent_at      timestamptz,
  completed_at timestamptz,
  reason       text,
  constraint device_message_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint device_message_status_check check (status in ('waiting', 'done', 'failed', 'superseded', 'expired')),
  constraint device_message_completion check ((status = 'waiting') = (completed_at is null)),
  constraint device_message_payload check ((status = 'waiting') = (payload is not null)),
  constraint device_message_reason check (reason is null or status in ('failed', 'expired')),
  constraint device_message_attempts check (attempts >= 0 and (sent_at is null) = (attempts = 0))
);

select platform.enable_tenant_isolation('connect.device_message');
grant update (payload, status, attempts, sent_at, completed_at, reason) on connect.device_message to labos_app;

-- The messages each device still has to take, and those a newer one with their key supersedes.
create index device_message_waiting_idx on connect.device_message (tenant_id, device_id, created_at) where status = 'waiting';
create index device_message_key_idx on connect.device_message (tenant_id, device_id, key) where status = 'waiting' and key is not null;
