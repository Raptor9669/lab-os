-- Consent by purpose, tied to the exact notice version shown (REQ-CONS-003, ADR-030).
--
-- A capture is one occasion on which a patient read the notice and chose: the version and the
-- language they were shown, the channel, when, who helped them, and the evidence, a one-time code
-- sent to a mobile number on their record and entered back. Each purpose they consented to becomes
-- a consent record, open until a later capture supersedes it or they withdraw it. The purposes they
-- left unticked are the notice's other purposes.

-- A one-time code sent to a mobile number on the patient's record. Only a hash of the code is kept.
create table consent.mobile_check (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  patient_id      uuid not null,
  channel         text not null,
  -- The number the code went to, and whose it is, as the evidence records them.
  mobile          text not null,
  relationship    text not null,
  code_hash       text not null,
  message_id      uuid not null,
  sent_at         timestamptz not null,
  expires_at      timestamptz not null,
  failed_attempts integer not null default 0,
  verified_at     timestamptz,
  -- The member of staff who sent it; null when the patient asked for it themselves.
  sent_by         uuid,
  retention_class text not null,
  retain_until    date,
  constraint mobile_check_tenant_id_key unique (tenant_id, id),
  constraint mobile_check_channel_known check (channel in ('sms', 'whatsapp')),
  constraint mobile_check_mobile_format check (mobile ~ '^[6-9][0-9]{9}$'),
  constraint mobile_check_relationship_format check (relationship ~ '^[a-z]+$'),
  constraint mobile_check_code_hash_format check (code_hash ~ '^[0-9a-f]{64}$'),
  constraint mobile_check_expires_after_sent check (expires_at > sent_at),
  constraint mobile_check_failed_attempts_counted check (failed_attempts between 0 and 5),
  constraint mobile_check_verified_in_time check (verified_at is null or verified_at between sent_at and expires_at)
);

select platform.enable_tenant_isolation('consent.mobile_check');

-- How many codes a patient was sent lately, for the limit.
create index mobile_check_patient_sent_idx on consent.mobile_check (tenant_id, patient_id, sent_at);

-- Only the attempts and the verification change, never the code or where it went.
revoke update on consent.mobile_check from labos_app;
grant update (failed_attempts, verified_at) on consent.mobile_check to labos_app;

create table consent.capture (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  patient_id        uuid not null,
  notice_version_id uuid not null,
  -- The language the patient read the notice in.
  language          text not null,
  channel           text not null,
  -- The evidence: each code backs one capture only.
  mobile_check_id   uuid not null,
  captured_at       timestamptz not null,
  -- The member of staff who helped; null when the patient chose on their own phone.
  captured_by       uuid,
  retention_class   text not null,
  retain_until      date,
  constraint capture_tenant_id_key unique (tenant_id, id),
  constraint capture_mobile_check_key unique (mobile_check_id),
  constraint capture_notice_version_fk foreign key (tenant_id, notice_version_id)
    references consent.notice_version (tenant_id, id),
  constraint capture_mobile_check_fk foreign key (tenant_id, mobile_check_id)
    references consent.mobile_check (tenant_id, id),
  constraint capture_language_format check (language ~ '^[a-z]{2,3}$'),
  constraint capture_channel_known check (channel in ('desk', 'qr', 'web'))
);

select platform.enable_tenant_isolation('consent.capture');

create index capture_patient_idx on consent.capture (tenant_id, patient_id, captured_at);

revoke update on consent.capture from labos_app;

create table consent.consent_record (
  id                  uuid primary key,
  tenant_id           uuid not null references platform.tenant (id),
  patient_id          uuid not null,
  purpose             text not null,
  capture_id          uuid not null,
  given_at            timestamptz not null,
  -- Set once, when a later capture asks again (superseded) or the patient withdraws (withdrawn).
  ended_at            timestamptz,
  ended_reason        text,
  ended_by_capture_id uuid,
  retention_class     text not null,
  retain_until        date,
  constraint consent_record_capture_fk foreign key (tenant_id, capture_id)
    references consent.capture (tenant_id, id),
  constraint consent_record_ended_by_capture_fk foreign key (tenant_id, ended_by_capture_id)
    references consent.capture (tenant_id, id),
  constraint consent_record_purpose_format check (purpose ~ '^[a-z][a-z0-9-]{0,63}$'),
  constraint consent_record_ended_reason_known check (ended_reason in ('superseded', 'withdrawn')),
  constraint consent_record_ended_with_reason check ((ended_at is null) = (ended_reason is null)),
  constraint consent_record_ended_after_given check (ended_at is null or ended_at >= given_at)
);

select platform.enable_tenant_isolation('consent.consent_record');

-- A patient holds at most one open consent for each purpose; Consents.has reads this index.
create unique index consent_record_open_key on consent.consent_record (tenant_id, patient_id, purpose)
  where ended_at is null;

-- Only the end changes, and only once.
revoke update on consent.consent_record from labos_app;
grant update (ended_at, ended_reason, ended_by_capture_id) on consent.consent_record to labos_app;

create function consent.consent_record_ends_once() returns trigger
  language plpgsql
  as $$
begin
  if old.ended_at is not null then
    raise exception 'consent record % has ended already', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger consent_record_ends_once
  before update on consent.consent_record
  for each row execute function consent.consent_record_ends_once();
