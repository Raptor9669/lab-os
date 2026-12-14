-- Consent on the patient's own phone (REQ-CONS-004, ADR-031).
--
-- The desk invites a patient to choose on their own phone: by a QR code its screen shows, or by a
-- link sent by SMS or WhatsApp to a number on their record. The link's token is the patient's
-- credential, and only its hash is kept. An invitation backs one capture, and a patient has at
-- most one open invitation: issuing another closes it.

create table consent.invitation (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  patient_id      uuid not null,
  channel         text not null,
  token_hash      text not null,
  -- Where a link sent by message went, and the message; all null for a QR code.
  mobile          text,
  relationship    text,
  message_channel text,
  message_id      uuid,
  issued_at       timestamptz not null,
  issued_by       uuid not null,
  expires_at      timestamptz not null,
  -- Set once: when the patient recorded their choices (answered), or a newer invitation replaced it.
  closed_at       timestamptz,
  closed_reason   text,
  retention_class text not null,
  retain_until    date,
  constraint invitation_tenant_id_key unique (tenant_id, id),
  constraint invitation_token_hash_key unique (tenant_id, token_hash),
  constraint invitation_channel_known check (channel in ('qr', 'web')),
  constraint invitation_token_hash_format check (token_hash ~ '^[0-9a-f]{64}$'),
  constraint invitation_sent_by_message check ((channel = 'web') = (message_id is not null)),
  constraint invitation_sent_to_number check (
    (mobile is null) = (message_id is null)
    and (relationship is null) = (message_id is null)
    and (message_channel is null) = (message_id is null)
  ),
  constraint invitation_mobile_format check (mobile ~ '^[6-9][0-9]{9}$'),
  constraint invitation_relationship_format check (relationship ~ '^[a-z]+$'),
  constraint invitation_message_channel_known check (message_channel in ('sms', 'whatsapp')),
  constraint invitation_expires_after_issued check (expires_at > issued_at),
  constraint invitation_closed_reason_known check (closed_reason in ('answered', 'replaced')),
  constraint invitation_closed_with_reason check ((closed_at is null) = (closed_reason is null)),
  constraint invitation_closed_after_issued check (closed_at is null or closed_at >= issued_at)
);

select platform.enable_tenant_isolation('consent.invitation');

-- A patient has at most one open invitation.
create unique index invitation_open_key on consent.invitation (tenant_id, patient_id)
  where closed_at is null;

-- Only the close changes, and only once.
revoke update on consent.invitation from labos_app;
grant update (closed_at, closed_reason) on consent.invitation to labos_app;

create function consent.invitation_closes_once() returns trigger
  language plpgsql
  as $$
begin
  if old.closed_at is not null then
    raise exception 'invitation % has closed already', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger invitation_closes_once
  before update on consent.invitation
  for each row execute function consent.invitation_closes_once();

-- The invitation a code was asked for through; null for a code the desk sent. A patient asks alone.
alter table consent.mobile_check
  add column invitation_id uuid,
  add constraint mobile_check_invitation_fk foreign key (tenant_id, invitation_id)
    references consent.invitation (tenant_id, id),
  add constraint mobile_check_patient_asked_alone check (invitation_id is null or sent_by is null);

-- The invitation a capture answered: one capture each, and none for a capture at the desk.
alter table consent.capture
  add column invitation_id uuid,
  add constraint capture_invitation_key unique (invitation_id),
  add constraint capture_invitation_fk foreign key (tenant_id, invitation_id)
    references consent.invitation (tenant_id, id),
  add constraint capture_invitation_for_own_phone check ((channel = 'desk') = (invitation_id is null)),
  add constraint capture_patient_chose_alone check (invitation_id is null or captured_by is null);
