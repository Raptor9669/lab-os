-- Reporting: delivering signed reports to patients by a link in a WhatsApp or SMS message, and the
-- page the link opens behind a date-of-birth or one-time-code check (implementation guide §10.6,
-- §12.2, §22.17, ADR-050).

-- How the lab delivers its reports: whether a report goes out on its own once signed, and how long a
-- link opens for (guide §10.6). A lab with no row has the defaults: automatic, 30 days.
create table reporting.delivery_settings (
  tenant_id  uuid primary key references platform.tenant (id),
  automatic  boolean not null,
  link_days  integer not null,
  updated_at timestamptz not null,
  updated_by uuid not null,
  version    integer not null,
  constraint delivery_settings_updater_fk foreign key (tenant_id, updated_by) references platform.app_user (tenant_id, id),
  constraint delivery_settings_link_days_check check (link_days between 1 and 90),
  constraint delivery_settings_version_check check (version > 0)
);

select platform.enable_tenant_isolation('reporting.delivery_settings');
grant update (automatic, link_days, updated_at, updated_by, version) on reporting.delivery_settings to labos_app;

-- Each time a signed version's link is sent to a patient's number (REQ-REPT-012). Every delivery has
-- a link of its own: the token's SHA-256 is kept, never the token, which only the message carries.
-- The patient and the message are other modules' (identity, integration), so they are named by ID.
create table reporting.delivery (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  report_id          uuid not null,
  version_id         uuid not null,
  patient_id         uuid not null,
  channel            text not null,
  -- The number as the patient's record had it, ten digits, and whose it is, such as self or parent.
  recipient          text not null,
  relationship       text not null,
  language           text not null,
  token_hash         text not null,
  message_id         uuid not null,
  status             text not null,
  -- Who sent it; null when it went out on its own once the report was signed.
  requested_by       uuid,
  queued_at          timestamptz not null,
  sent_at            timestamptz,
  failed_at          timestamptz,
  expires_at         timestamptz not null,
  -- Wrong dates of birth and codes since the link last opened or unlocked: the fifth locks it for an hour.
  failed_checks      integer not null default 0,
  locked_until       timestamptz,
  -- The opening a passed check gives, for a few minutes: the page and the PDF ask for it.
  opening_hash       text,
  opening_expires_at timestamptz,
  opened_at          timestamptz,
  -- The retention engine sets the date (plan §4.7).
  retention_class    text not null,
  retain_until       date,
  constraint delivery_tenant_id_key unique (tenant_id, id),
  constraint delivery_token_hash_key unique (token_hash),
  constraint delivery_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id),
  constraint delivery_version_fk foreign key (tenant_id, version_id) references reporting.report_version (tenant_id, id),
  constraint delivery_requester_fk foreign key (tenant_id, requested_by) references platform.app_user (tenant_id, id),
  constraint delivery_channel_check check (channel in ('whatsapp', 'sms')),
  constraint delivery_recipient_check check (recipient ~ '^[6-9][0-9]{9}$'),
  constraint delivery_relationship_check check (char_length(relationship) between 1 and 40),
  constraint delivery_language_check check (language ~ '^[a-z]{2,3}$'),
  constraint delivery_token_hash_check check (token_hash ~ '^[0-9a-f]{64}$'),
  constraint delivery_status_check check (status in ('queued', 'sent', 'failed')),
  constraint delivery_sent_check check ((status = 'sent') = (sent_at is not null)),
  constraint delivery_failed_check check ((status = 'failed') = (failed_at is not null)),
  constraint delivery_expiry_check check (expires_at > queued_at),
  constraint delivery_failed_checks_check check (failed_checks between 0 and 5),
  constraint delivery_opening_check check ((opening_hash is null) = (opening_expires_at is null)),
  constraint delivery_opening_hash_check check (opening_hash ~ '^[0-9a-f]{64}$')
);

select platform.enable_tenant_isolation('reporting.delivery');
grant update (
  status, sent_at, failed_at, failed_checks, locked_until, opening_hash, opening_expires_at, opened_at
) on reporting.delivery to labos_app;

create index delivery_report_idx on reporting.delivery (tenant_id, report_id, queued_at);
-- A signed version goes out on its own once at most, however often its signing is heard of.
create unique index delivery_automatic_key on reporting.delivery (tenant_id, version_id) where requested_by is null;
create index delivery_message_idx on reporting.delivery (tenant_id, message_id);

-- The one-time codes that open a link for a patient whose record has no exact date of birth, sent to
-- the number and by the channel the link went to (REQ-REPT-013). Only a hash of each is kept.
create table reporting.delivery_code (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  delivery_id     uuid not null,
  code_hash       text not null,
  message_id      uuid not null,
  sent_at         timestamptz not null,
  expires_at      timestamptz not null,
  failed_attempts integer not null default 0,
  verified_at     timestamptz,
  constraint delivery_code_delivery_fk foreign key (tenant_id, delivery_id) references reporting.delivery (tenant_id, id),
  constraint delivery_code_hash_check check (code_hash ~ '^[0-9a-f]{64}$'),
  constraint delivery_code_expiry_check check (expires_at > sent_at),
  constraint delivery_code_attempts_check check (failed_attempts between 0 and 5)
);

select platform.enable_tenant_isolation('reporting.delivery_code');
grant update (failed_attempts, verified_at) on reporting.delivery_code to labos_app;

create index delivery_code_delivery_idx on reporting.delivery_code (tenant_id, delivery_id, sent_at);
