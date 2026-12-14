-- The breach register (REQ-CONS-008, REQ-CONS-009, ADR-034).
--
-- An incident is reported by anyone on staff and worked by the lab admin. Every deadline counts
-- from when the lab became aware of it: CERT-In within 6 hours, the Board and each affected
-- patient without delay, the Board's detailed report within 72 hours or the later date the Board
-- allowed. It describes what happened and never names a patient: the patients it affects are
-- rows of IDs. A drill takes every step and sends nothing.

create table consent.breach_incident (
  id                          uuid primary key,
  tenant_id                   uuid not null references platform.tenant (id),
  drill                       boolean not null,
  summary                     text not null,
  description                 text not null,
  location                    text,
  occurred_from               timestamptz,
  occurred_until              timestamptz,
  aware_at                    timestamptz not null,
  reported_at                 timestamptz not null,
  reported_by                 uuid not null,
  -- The latest assessment's version; 0 before the first.
  assessment_version          integer not null default 0,
  cert_in_reported_at         timestamptz,
  cert_in_reference           text,
  board_intimated_at          timestamptz,
  board_intimation_reference  text,
  -- Each notice to the Board as it was sent, as JSON, and the patients' notice in each language
  -- as it was fixed when the first patients were added, each with its template's version.
  board_intimation            text,
  board_extended_until        timestamptz,
  board_extension_reference   text,
  board_reported_at           timestamptz,
  board_report_reference      text,
  board_report                text,
  patient_notice              text,
  patients_first_added_at     timestamptz,
  lessons                     text,
  closed_at                   timestamptz,
  closed_by                   uuid,
  retention_class             text not null,
  retain_until                date,
  constraint breach_incident_tenant_id_key unique (tenant_id, id),
  constraint breach_incident_summary_length check (length(btrim(summary)) between 1 and 200),
  constraint breach_incident_description_length check (length(btrim(description)) between 1 and 4000),
  constraint breach_incident_location_length check (location is null or length(btrim(location)) between 1 and 500),
  constraint breach_incident_occurred_in_order check (occurred_until is null or occurred_from is null or occurred_from <= occurred_until),
  constraint breach_incident_aware_after_start check (occurred_from is null or aware_at >= occurred_from),
  constraint breach_incident_reported_after_aware check (reported_at >= aware_at),
  constraint breach_incident_assessment_version check (assessment_version >= 0),
  constraint breach_incident_cert_in_whole check (cert_in_reference is null or cert_in_reported_at is not null),
  constraint breach_incident_intimation_whole
    check ((board_intimated_at is null) = (board_intimation is null)
           and (board_intimation_reference is null or board_intimated_at is not null)),
  constraint breach_incident_report_whole
    check ((board_reported_at is null) = (board_report is null)
           and (board_report_reference is null or board_reported_at is not null)),
  constraint breach_incident_extension_whole check ((board_extended_until is null) = (board_extension_reference is null)),
  constraint breach_incident_patients_whole check ((patient_notice is null) = (patients_first_added_at is null)),
  constraint breach_incident_notices_json check (
    (board_intimation is null or board_intimation is json object)
    and (board_report is null or board_report is json object)
    and (patient_notice is null or patient_notice is json array)
  ),
  constraint breach_incident_reference_length check (
    coalesce(length(cert_in_reference), 1) between 1 and 200
    and coalesce(length(board_intimation_reference), 1) between 1 and 200
    and coalesce(length(board_report_reference), 1) between 1 and 200
    and coalesce(length(board_extension_reference), 1) between 1 and 200
  ),
  constraint breach_incident_closed_whole
    check ((closed_at is null) = (closed_by is null) and (closed_at is null) = (lessons is null)),
  constraint breach_incident_lessons_length check (lessons is null or length(btrim(lessons)) between 1 and 2000)
);

select platform.enable_tenant_isolation('consent.breach_incident');

create index breach_incident_open_idx on consent.breach_incident (tenant_id, aware_at) where closed_at is null;
create index breach_incident_closed_idx on consent.breach_incident (tenant_id, closed_at) where closed_at is not null;

-- What was reported never changes. Each obligation, the extension and the closing are set by the
-- use cases; once closed, nothing changes.
revoke update on consent.breach_incident from labos_app;
grant update (assessment_version, cert_in_reported_at, cert_in_reference, board_intimated_at,
              board_intimation_reference, board_intimation, board_extended_until, board_extension_reference,
              board_reported_at, board_report_reference, board_report, patient_notice, patients_first_added_at,
              lessons, closed_at, closed_by)
  on consent.breach_incident to labos_app;

create function consent.breach_incident_sets_once() returns trigger
  language plpgsql
  as $$
begin
  if old.closed_at is not null then
    raise exception 'breach incident % is closed', old.id using errcode = 'check_violation';
  end if;
  if (old.cert_in_reported_at is not null and new.cert_in_reported_at is distinct from old.cert_in_reported_at)
     or (old.board_intimated_at is not null and new.board_intimated_at is distinct from old.board_intimated_at)
     or (old.board_reported_at is not null and new.board_reported_at is distinct from old.board_reported_at)
     or (old.patient_notice is not null and new.patient_notice is distinct from old.patient_notice) then
    raise exception 'breach incident % has that recorded already', old.id using errcode = 'check_violation';
  end if;
  if old.board_reported_at is not null and new.board_extended_until is distinct from old.board_extended_until then
    raise exception 'breach incident % has its report sent', old.id using errcode = 'check_violation';
  end if;
  if new.assessment_version < old.assessment_version then
    raise exception 'breach incident % has a later assessment', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger breach_incident_sets_once
  before update on consent.breach_incident
  for each row execute function consent.breach_incident_sets_once();

-- Each version of an incident's assessment. A revision is a new version; none is rewritten.
create table consent.breach_assessment (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  breach_id          uuid not null,
  version            integer not null,
  assessed_at        timestamptz not null,
  assessed_by        uuid not null,
  personal_data      boolean not null,
  cert_in            boolean not null,
  kind               text not null,
  data               text[] not null,
  affected_estimate  integer,
  consequences       text[] not null,
  measures           text[] not null,
  steps              text[] not null,
  impact             text,
  mitigation         text,
  facts              text,
  findings           text,
  remedial           text,
  retention_class    text not null,
  retain_until       date,
  constraint breach_assessment_version_key unique (breach_id, version),
  constraint breach_assessment_breach_fk foreign key (tenant_id, breach_id)
    references consent.breach_incident (tenant_id, id),
  constraint breach_assessment_version_positive check (version > 0),
  constraint breach_assessment_kind_known
    check (kind in ('lost_device', 'wrong_recipient', 'unauthorised_access', 'malware', 'processor', 'paper_records', 'other')),
  constraint breach_assessment_data_known
    check (data <@ array['identity', 'contact', 'results', 'requisitions', 'payments', 'consent']),
  constraint breach_assessment_consequences_known
    check (consequences <@ array['unwanted_contact', 'fraud', 'health_disclosure', 'report_delay', 'report_error']),
  constraint breach_assessment_measures_known
    check (measures <@ array['contained', 'access_revoked', 'recovered', 'police', 'safeguards_reviewed']),
  constraint breach_assessment_steps_known
    check (steps <@ array['beware_calls', 'keep_codes', 'check_reports', 'tell_lab']),
  constraint breach_assessment_personal_whole
    check (not personal_data or (cardinality(data) > 0 and affected_estimate is not null and impact is not null)),
  constraint breach_assessment_estimate_range check (affected_estimate is null or affected_estimate between 0 and 100000000),
  constraint breach_assessment_text_length check (
    coalesce(length(btrim(impact)), 1) between 1 and 2000
    and coalesce(length(btrim(mitigation)), 1) between 1 and 2000
    and coalesce(length(btrim(facts)), 1) between 1 and 4000
    and coalesce(length(btrim(findings)), 1) between 1 and 2000
    and coalesce(length(btrim(remedial)), 1) between 1 and 2000
  )
);

select platform.enable_tenant_isolation('consent.breach_assessment');

revoke update on consent.breach_assessment from labos_app;

-- The incident's timeline: every step and note, in order. Nothing in it is rewritten.
create table consent.breach_event (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  breach_id        uuid not null,
  at               timestamptz not null,
  -- The member of staff who took the step; null for the system.
  actor            uuid,
  kind             text not null,
  note             text,
  version          integer,
  reference        text,
  count            integer,
  until            timestamptz,
  retention_class  text not null,
  retain_until     date,
  constraint breach_event_breach_fk foreign key (tenant_id, breach_id)
    references consent.breach_incident (tenant_id, id),
  constraint breach_event_kind_known check (kind in ('reported', 'assessed', 'note', 'cert_in_reported', 'board_intimated',
                                                     'board_extended', 'board_reported', 'patients_added', 'closed')),
  constraint breach_event_note_whole check ((kind = 'note') = (note is not null)),
  constraint breach_event_note_length check (note is null or length(btrim(note)) between 1 and 2000),
  constraint breach_event_version_whole check ((kind = 'assessed') = (version is not null)),
  constraint breach_event_count_whole check ((kind = 'patients_added') = (count is not null)),
  constraint breach_event_until_whole check ((kind = 'board_extended') = (until is not null))
);

select platform.enable_tenant_isolation('consent.breach_event');

create index breach_event_breach_idx on consent.breach_event (tenant_id, breach_id, at);

revoke update on consent.breach_event from labos_app;

-- The patients an incident affects, and how each was told: a message with a link to their
-- privacy page, or not at all when no mobile number is on their record. A drill's are held.
create table consent.breach_recipient (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  breach_id        uuid not null,
  patient_id       uuid not null,
  added_at         timestamptz not null,
  status           text not null,
  sent_at          timestamptz,
  message_id       uuid,
  retention_class  text not null,
  retain_until     date,
  constraint breach_recipient_patient_key unique (breach_id, patient_id),
  constraint breach_recipient_breach_fk foreign key (tenant_id, breach_id)
    references consent.breach_incident (tenant_id, id),
  constraint breach_recipient_status_known check (status in ('waiting', 'told', 'unreachable', 'held')),
  constraint breach_recipient_told_whole check ((status = 'told') = (message_id is not null and sent_at is not null))
);

select platform.enable_tenant_isolation('consent.breach_recipient');

-- The sender's queue, and the notices on a patient's privacy page.
create index breach_recipient_waiting_idx on consent.breach_recipient (tenant_id, breach_id) where status = 'waiting';
create index breach_recipient_patient_idx on consent.breach_recipient (tenant_id, patient_id);

revoke update on consent.breach_recipient from labos_app;
grant update (status, sent_at, message_id) on consent.breach_recipient to labos_app;

create function consent.breach_recipient_told_once() returns trigger
  language plpgsql
  as $$
begin
  if old.status <> 'waiting' then
    raise exception 'breach recipient % is settled', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger breach_recipient_told_once
  before update on consent.breach_recipient
  for each row execute function consent.breach_recipient_told_once();

-- The records of processing as each review kept them (REQ-CONS-010). None is rewritten.
create table consent.processing_review (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  number           integer not null,
  recorded_at      timestamptz not null,
  recorded_by      uuid not null,
  note             text,
  record           text not null,
  retention_class  text not null,
  retain_until     date,
  constraint processing_review_number_key unique (tenant_id, number),
  constraint processing_review_number_positive check (number > 0),
  constraint processing_review_note_length check (note is null or length(btrim(note)) between 1 and 1000),
  constraint processing_review_record_json check (record is json object)
);

select platform.enable_tenant_isolation('consent.processing_review');

revoke update on consent.processing_review from labos_app;
