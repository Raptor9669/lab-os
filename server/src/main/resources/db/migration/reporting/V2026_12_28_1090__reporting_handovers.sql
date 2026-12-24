-- Reporting: who still has to get each signed report (ADR-142).

-- One row for the patient, and one for each doctor who had an earlier version, opened when a version
-- is signed or a signed report is voided. It closes once that person has the version: by a link that
-- was sent, a print that came out, or what staff recorded. The open ones are the desk's list.
create table reporting.handover (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  report_id       uuid not null,
  version_id      uuid not null,
  site_id         uuid not null,
  -- Whose report it was then: a voided one is told to the patient it named, whoever the visit goes to.
  patient_id      uuid not null,
  -- The doctor it is for; null when it is the patient's.
  practitioner_id uuid,
  cause           text not null,
  -- Why it hasn't gone yet.
  waiting         text not null,
  waiting_since   timestamptz not null,
  opened_at       timestamptz not null,
  closed_at       timestamptz,
  closed_as       text,
  -- Who recorded it; null when it closed on its own.
  closed_by       uuid,
  -- Whom staff told and how, as they typed it.
  note            text,
  constraint handover_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id),
  constraint handover_version_fk foreign key (tenant_id, version_id) references reporting.report_version (tenant_id, id),
  constraint handover_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint handover_closer_fk foreign key (tenant_id, closed_by) references platform.app_user (tenant_id, id),
  constraint handover_cause_check check (cause in ('signed', 'final', 'amended', 'voided')),
  constraint handover_waiting_check check (waiting in (
    'sending', 'failed', 'withdrawn', 'held-for-dues', 'sensitive', 'no-consent', 'no-mobile', 'no-email', 'not-automatic', 'voided'
  )),
  constraint handover_voided_check check ((cause = 'voided') = (waiting = 'voided')),
  constraint handover_closed_as_check check (closed_as in ('sent', 'printed', 'handed-over', 'told', 'replaced')),
  constraint handover_closed_check check (
    (closed_at is null) = (closed_as is null)
    and (closed_by is not null) = (closed_as is not null and closed_as in ('handed-over', 'told'))
    and (closed_as is distinct from 'told' or note is not null)
    and (note is null or closed_by is not null)
  ),
  constraint handover_note_check check (char_length(note) between 1 and 500)
);

select platform.enable_tenant_isolation('reporting.handover');
grant update (waiting, waiting_since, closed_at, closed_as, closed_by, note) on reporting.handover to labos_app;
grant select, delete on reporting.handover to labos_retention;

-- A version is one person's once, except that voiding it opens another: they are told not to use it.
create unique index handover_person_key on reporting.handover (tenant_id, version_id, practitioner_id, (cause = 'voided'))
  nulls not distinct;
create index handover_report_idx on reporting.handover (tenant_id, report_id);
create index handover_open_idx on reporting.handover (tenant_id, site_id, opened_at) where closed_at is null;
create index handover_waiting_idx on reporting.handover (tenant_id, waiting, patient_id) where closed_at is null;
create index report_print_report_idx on reporting.report_print (tenant_id, report_id);
