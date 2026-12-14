-- Each text message a lab sends to a patient (REQ-INTG-001). A use case queues it in its own
-- transaction; a job delivers it after the commit, retrying with backoff, and marks it failed once
-- the retries run out (implementation guide §12.1).

create table integration.outbound_message (
  id                  uuid primary key,
  tenant_id           uuid not null references platform.tenant (id),
  channel             text not null,
  -- An Indian mobile number, ten digits.
  recipient           text not null,
  -- The message template's key, such as consent.mobile-check, and the language it is sent in.
  template            text not null,
  language            text not null,
  -- The template's values. A sensitive message's values, such as a one-time code, are erased once
  -- it is sent or fails for good.
  parameters          jsonb,
  sensitive           boolean not null,
  status              text not null,
  attempts            integer not null default 0,
  -- Why the last attempt failed: the kind of failure, never the provider's reply, which may quote
  -- the message.
  last_error          text,
  provider_message_id text,
  queued_at           timestamptz not null,
  sent_at             timestamptz,
  failed_at           timestamptz,
  -- The retention engine sets the date (plan §4.7).
  retention_class     text not null,
  retain_until        date,
  constraint outbound_message_channel_known check (channel in ('sms', 'whatsapp')),
  constraint outbound_message_recipient_format check (recipient ~ '^[6-9][0-9]{9}$'),
  constraint outbound_message_template_format check (template ~ '^[a-z][a-z0-9-]*(\.[a-z][a-z0-9-]*)+$'),
  constraint outbound_message_language_format check (language ~ '^[a-z]{2,3}$'),
  constraint outbound_message_parameters_object check (parameters is null or jsonb_typeof(parameters) = 'object'),
  constraint outbound_message_status_known check (status in ('queued', 'sent', 'failed')),
  constraint outbound_message_attempts_counted check (attempts >= 0),
  constraint outbound_message_last_error_length check (char_length(last_error) <= 200),
  constraint outbound_message_provider_id_length check (char_length(provider_message_id) <= 200),
  constraint outbound_message_sent_when_sent check ((status = 'sent') = (sent_at is not null)),
  constraint outbound_message_failed_when_failed check ((status = 'failed') = (failed_at is not null)),
  constraint outbound_message_sensitive_erased check (not sensitive or status = 'queued' or parameters is null),
  constraint outbound_message_values_kept check (sensitive or parameters is not null)
);

select platform.enable_tenant_isolation('integration.outbound_message');

-- The ops console lists the messages that failed for good (guide §12.1).
create index outbound_message_failed_idx on integration.outbound_message (tenant_id, failed_at)
  where status = 'failed';
