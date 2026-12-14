-- Rights requests: access, correction, erasure, nomination and grievances (REQ-CONS-006, ADR-033).
--
-- A request is received at the desk, by phone, email or letter, which staff record, or on the
-- patient's privacy page. Its identity check, by a one-time code or a document the staff saw, comes
-- before any work. It is due a set period after it was received; it is escalated when due soon and
-- when overdue, once each. It closes once, with an outcome and an answer to the patient.

create table consent.rights_request (
  id                         uuid primary key,
  tenant_id                  uuid not null references platform.tenant (id),
  patient_id                 uuid not null,
  type                       text not null,
  channel                    text not null,
  received_at                timestamptz not null,
  -- The member of staff who recorded it; null on the privacy page.
  received_by                uuid,
  -- The link the patient used; null when staff recorded it.
  privacy_link_id            uuid,
  -- The language the patient is written to in.
  language                   text not null,
  -- What the patient asks, in their words.
  details                    text not null,
  -- For a nomination: whom the patient names to act for them.
  nominee_name               text,
  nominee_relationship       text,
  nominee_mobile             text,
  due_at                     timestamptz not null,
  identity_method            text,
  -- The kind of document the staff saw; never its number.
  identity_document          text,
  mobile_check_id            uuid,
  identity_checked_at        timestamptz,
  identity_checked_by        uuid,
  due_soon_escalated_at      timestamptz,
  overdue_escalated_at       timestamptz,
  outcome                    text,
  response                   text,
  -- For an erasure: the retention schedule's entries for the records kept.
  kept                       text[],
  closed_at                  timestamptz,
  closed_by                  uuid,
  retention_class            text not null,
  retain_until               date,
  constraint rights_request_tenant_id_key unique (tenant_id, id),
  constraint rights_request_mobile_check_key unique (mobile_check_id),
  constraint rights_request_privacy_link_fk foreign key (tenant_id, privacy_link_id)
    references consent.privacy_link (tenant_id, id),
  constraint rights_request_mobile_check_fk foreign key (tenant_id, mobile_check_id)
    references consent.mobile_check (tenant_id, id),
  constraint rights_request_type_known
    check (type in ('access', 'correction', 'erasure', 'nomination', 'grievance')),
  constraint rights_request_channel_known check (channel in ('desk', 'phone', 'email', 'letter', 'web')),
  constraint rights_request_web_by_link check ((channel = 'web') = (privacy_link_id is not null)),
  constraint rights_request_staff_record check ((channel = 'web') = (received_by is null)),
  constraint rights_request_language_format check (language ~ '^[a-z]{2,3}$'),
  constraint rights_request_details_length check (length(btrim(details)) between 1 and 2000),
  constraint rights_request_nominee_whole
    check ((type = 'nomination') = (nominee_name is not null and nominee_relationship is not null and nominee_mobile is not null)),
  constraint rights_request_nominee_mobile_format check (nominee_mobile is null or nominee_mobile ~ '^[6-9][0-9]{9}$'),
  constraint rights_request_due_after_received check (due_at > received_at),
  constraint rights_request_identity_method_known check (identity_method in ('code', 'document')),
  constraint rights_request_identity_whole check (
    (identity_method is null and identity_checked_at is null and identity_document is null and mobile_check_id is null)
    or (identity_method = 'code' and identity_checked_at is not null and mobile_check_id is not null and identity_document is null)
    or (identity_method = 'document' and identity_checked_at is not null and identity_checked_by is not null
        and identity_document is not null and mobile_check_id is null)
  ),
  constraint rights_request_identity_document_known
    check (identity_document in ('aadhaar', 'pan', 'voter-id', 'driving-licence', 'passport', 'other')),
  constraint rights_request_web_checked_by_code check (channel <> 'web' or identity_method = 'code'),
  constraint rights_request_outcome_known check (outcome in ('completed', 'partly-completed', 'refused')),
  constraint rights_request_closed_whole check (
    (closed_at is null) = (outcome is null) and (closed_at is null) = (response is null) and (closed_at is null) = (closed_by is null)
  ),
  constraint rights_request_worked_once_checked check (outcome is null or outcome = 'refused' or identity_checked_at is not null),
  constraint rights_request_kept_for_erasure check (kept is null or (type = 'erasure' and outcome <> 'completed')),
  constraint rights_request_response_length check (response is null or length(btrim(response)) between 1 and 2000)
);

select platform.enable_tenant_isolation('consent.rights_request');

-- The admin's queue: open requests by deadline; and a patient's requests.
create index rights_request_open_due_idx on consent.rights_request (tenant_id, due_at) where closed_at is null;
create index rights_request_patient_idx on consent.rights_request (tenant_id, patient_id, received_at);

-- What was asked never changes. The identity check, the escalations and the closing are each set once.
revoke update on consent.rights_request from labos_app;
grant update (identity_method, identity_document, mobile_check_id, identity_checked_at, identity_checked_by,
              due_soon_escalated_at, overdue_escalated_at, outcome, response, kept, closed_at, closed_by)
  on consent.rights_request to labos_app;

create function consent.rights_request_sets_once() returns trigger
  language plpgsql
  as $$
begin
  if old.closed_at is not null then
    raise exception 'rights request % is closed', old.id using errcode = 'check_violation';
  end if;
  if old.identity_checked_at is not null and new.identity_checked_at is distinct from old.identity_checked_at then
    raise exception 'rights request % has its identity checked already', old.id using errcode = 'check_violation';
  end if;
  if (old.due_soon_escalated_at is not null and new.due_soon_escalated_at is distinct from old.due_soon_escalated_at)
     or (old.overdue_escalated_at is not null and new.overdue_escalated_at is distinct from old.overdue_escalated_at) then
    raise exception 'rights request % was escalated already', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger rights_request_sets_once
  before update on consent.rights_request
  for each row execute function consent.rights_request_sets_once();

-- The nominee a patient named through a completed nomination; a later one replaces it.
create table consent.nominee (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  patient_id       uuid not null,
  rights_request_id uuid not null,
  name             text not null,
  relationship     text not null,
  mobile           text not null,
  named_at         timestamptz not null,
  replaced_at      timestamptz,
  retention_class  text not null,
  retain_until     date,
  constraint nominee_rights_request_key unique (rights_request_id),
  constraint nominee_rights_request_fk foreign key (tenant_id, rights_request_id)
    references consent.rights_request (tenant_id, id),
  constraint nominee_mobile_format check (mobile ~ '^[6-9][0-9]{9}$'),
  constraint nominee_replaced_after_named check (replaced_at is null or replaced_at >= named_at)
);

select platform.enable_tenant_isolation('consent.nominee');

create unique index nominee_current_key on consent.nominee (tenant_id, patient_id) where replaced_at is null;

revoke update on consent.nominee from labos_app;
grant update (replaced_at) on consent.nominee to labos_app;

-- A code asked for on the privacy page names the link it was asked through.
alter table consent.mobile_check
  add column privacy_link_id uuid,
  add constraint mobile_check_privacy_link_fk foreign key (tenant_id, privacy_link_id)
    references consent.privacy_link (tenant_id, id),
  add constraint mobile_check_one_scope check (invitation_id is null or privacy_link_id is null),
  add constraint mobile_check_page_by_patient check (privacy_link_id is null or sent_by is null);
