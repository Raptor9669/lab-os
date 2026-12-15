-- The connect schema: Lab Connect devices, their certificates, the codes they enrol with, their
-- printers and the print jobs sent to them (REQ-CONN-001 to REQ-CONN-005, ADR-042, guide §22.6).

create schema connect;
grant usage on schema connect to labos_app;

-- Read and insert only, unless a table grants more below: nothing here is ever deleted.
alter default privileges for role labos_owner in schema connect
  grant select, insert on tables to labos_app;

-- A one-time code the lab admin makes for enrolling one device at a site. Only the code's SHA-256
-- hash is kept; the code is shown once, to the lab admin who made it.
create table connect.enrolment_code (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  site_id     uuid not null,
  code_hash   text not null,
  -- What staff will call the device it enrols.
  device_name text not null,
  created_at  timestamptz not null,
  created_by  uuid not null,
  expires_at  timestamptz not null,
  -- When a device enrolled with it, and which: a code is used once.
  used_at     timestamptz,
  device_id   uuid,
  constraint enrolment_code_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint enrolment_code_hash_key unique (tenant_id, code_hash),
  constraint enrolment_code_expiry check (expires_at > created_at),
  constraint enrolment_code_use check ((used_at is null) = (device_id is null))
);

select platform.enable_tenant_isolation('connect.enrolment_code');
grant update (used_at, device_id) on connect.enrolment_code to labos_app;

-- A Lab Connect agent on a PC at one of the lab's sites. The signing helper comes with reports.
create table connect.device (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  site_id          uuid not null,
  kind             text not null,
  name             text not null,
  status           text not null,
  enrolled_at      timestamptz not null,
  -- The lab admin who made the code it enrolled with.
  enrolled_by      uuid not null,
  revoked_at       timestamptz,
  revoked_by       uuid,
  -- As the agent last said hello.
  agent_version    text,
  protocol_version integer,
  -- The server's clock less the agent's at that hello, in milliseconds.
  clock_offset_ms  bigint,
  last_seen_at     timestamptz,
  constraint device_tenant_id_key unique (tenant_id, id),
  constraint device_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint device_kind_check check (kind in ('agent')),
  constraint device_status_check check (status in ('active', 'revoked')),
  constraint device_revocation check ((status = 'revoked') = (revoked_at is not null) and (revoked_at is null) = (revoked_by is null))
);

select platform.enable_tenant_isolation('connect.device');
grant update (status, revoked_at, revoked_by, agent_version, protocol_version, clock_offset_ms, last_seen_at)
  on connect.device to labos_app;

create index device_site_idx on connect.device (tenant_id, site_id);

-- Every certificate the device CA issued to a device, by its serial number in hex. Once a device
-- uses a newer certificate, the older ones are superseded and refused.
create table connect.device_certificate (
  serial        text primary key,
  tenant_id     uuid not null references platform.tenant (id),
  device_id     uuid not null,
  issued_at     timestamptz not null,
  expires_at    timestamptz not null,
  superseded_at timestamptz,
  constraint device_certificate_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint device_certificate_serial_format check (serial ~ '^[0-9a-f]{1,40}$'),
  constraint device_certificate_dates check (expires_at > issued_at)
);

select platform.enable_tenant_isolation('connect.device_certificate');
grant update (superseded_at) on connect.device_certificate to labos_app;

create index device_certificate_device_idx on connect.device_certificate (tenant_id, device_id, issued_at);

-- A printer a device reaches on the lab's network, which takes raw printer commands.
create table connect.printer (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  device_id  uuid not null,
  name       text not null,
  language   text not null,
  host       text not null,
  port       integer not null,
  status     text not null,
  created_at timestamptz not null,
  created_by uuid not null,
  removed_at timestamptz,
  removed_by uuid,
  constraint printer_tenant_id_key unique (tenant_id, id),
  constraint printer_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint printer_language_check check (language in ('zpl', 'tspl')),
  constraint printer_port_check check (port between 1 and 65535),
  constraint printer_status_check check (status in ('active', 'removed')),
  constraint printer_removal check ((status = 'removed') = (removed_at is not null) and (removed_at is null) = (removed_by is null))
);

select platform.enable_tenant_isolation('connect.printer');
grant update (status, removed_at, removed_by) on connect.printer to labos_app;

-- A device's printers have names of their own.
create unique index printer_name_key on connect.printer (tenant_id, device_id, lower(name)) where status = 'active';

-- A print job for a printer, sent to its device until the device acknowledges it. The printer
-- commands name patients, so they are cleared once the job is done with, and kept no longer.
create table connect.print_job (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  device_id    uuid not null,
  printer_id   uuid not null,
  data         bytea,
  status       text not null,
  attempts     integer not null default 0,
  created_at   timestamptz not null,
  created_by   uuid,
  expires_at   timestamptz not null,
  -- When it was last sent to the device.
  sent_at      timestamptz,
  completed_at timestamptz,
  reason       text,
  constraint print_job_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id),
  constraint print_job_printer_fk foreign key (tenant_id, printer_id) references connect.printer (tenant_id, id),
  constraint print_job_status_check check (status in ('waiting', 'printed', 'failed', 'expired')),
  constraint print_job_completion check ((status = 'waiting') = (completed_at is null)),
  constraint print_job_data check ((status = 'waiting') = (data is not null)),
  constraint print_job_reason check (reason is null or status in ('failed', 'expired')),
  constraint print_job_attempts check (attempts >= 0 and (sent_at is null) = (attempts = 0))
);

select platform.enable_tenant_isolation('connect.print_job');
grant update (data, status, attempts, sent_at, completed_at, reason) on connect.print_job to labos_app;

-- The jobs each device still has to take.
create index print_job_waiting_idx on connect.print_job (tenant_id, device_id, created_at) where status = 'waiting';

-- The messages each device sent that the server has processed, so a message sent twice is
-- processed once (guide §11.3).
create table connect.device_inbox (
  tenant_id   uuid not null references platform.tenant (id),
  device_id   uuid not null,
  message_id  uuid not null,
  received_at timestamptz not null,
  constraint device_inbox_pkey primary key (tenant_id, device_id, message_id),
  constraint device_inbox_device_fk foreign key (tenant_id, device_id) references connect.device (tenant_id, id)
);

select platform.enable_tenant_isolation('connect.device_inbox');
