-- Withdrawing consent at the desk or from the privacy page (REQ-CONS-005, ADR-032).
--
-- A withdrawal is the patient's request to stop one or more purposes. At the desk a member of
-- staff records it; on the privacy page the patient makes it themselves, through a privacy link
-- the lab sent them. Each consent record it ends cites it. A privacy link's token is the
-- patient's credential, and only its hash is kept.

create table consent.privacy_link (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  patient_id      uuid not null,
  token_hash      text not null,
  issued_at       timestamptz not null,
  expires_at      timestamptz not null,
  retention_class text not null,
  retain_until    date,
  constraint privacy_link_tenant_id_key unique (tenant_id, id),
  constraint privacy_link_token_hash_key unique (tenant_id, token_hash),
  constraint privacy_link_token_hash_format check (token_hash ~ '^[0-9a-f]{64}$'),
  constraint privacy_link_expires_after_issued check (expires_at > issued_at)
);

select platform.enable_tenant_isolation('consent.privacy_link');

revoke update on consent.privacy_link from labos_app;

create table consent.withdrawal (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  patient_id      uuid not null,
  channel         text not null,
  withdrawn_at    timestamptz not null,
  -- The member of staff who recorded it at the desk; null on the privacy page.
  withdrawn_by    uuid,
  -- The link the patient used; null at the desk.
  privacy_link_id uuid,
  retention_class text not null,
  retain_until    date,
  constraint withdrawal_tenant_id_key unique (tenant_id, id),
  constraint withdrawal_privacy_link_fk foreign key (tenant_id, privacy_link_id)
    references consent.privacy_link (tenant_id, id),
  constraint withdrawal_channel_known check (channel in ('desk', 'web')),
  constraint withdrawal_desk_by_staff check ((channel = 'desk') = (withdrawn_by is not null)),
  constraint withdrawal_web_by_link check ((channel = 'web') = (privacy_link_id is not null))
);

select platform.enable_tenant_isolation('consent.withdrawal');

create index withdrawal_patient_idx on consent.withdrawal (tenant_id, patient_id, withdrawn_at);

revoke update on consent.withdrawal from labos_app;

-- A consent record ends by a capture (superseded, or left unticked) or by a withdrawal, never both.
alter table consent.consent_record
  add column ended_by_withdrawal_id uuid,
  add constraint consent_record_ended_by_withdrawal_fk foreign key (tenant_id, ended_by_withdrawal_id)
    references consent.withdrawal (tenant_id, id),
  add constraint consent_record_ended_by_one check (ended_by_capture_id is null or ended_by_withdrawal_id is null),
  add constraint consent_record_withdrawal_withdraws check (ended_by_withdrawal_id is null or ended_reason = 'withdrawn');

grant update (ended_by_withdrawal_id) on consent.consent_record to labos_app;
