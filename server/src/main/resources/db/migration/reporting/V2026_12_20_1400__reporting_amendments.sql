-- Amending signed reports (implementation guide §10.6, §22.17, ADR-073). A signatory reopens a
-- signed report with a reason: it is a draft or ready again, following its results, and its signed
-- version stands until the next one is signed, which supersedes it and carries the reason.

alter table reporting.report
  add column amends               integer,
  add column amendment_reason     text,
  add column amendment_started_at timestamptz,
  add column amendment_started_by uuid,
  drop constraint report_ready_check,
  add constraint report_ready_check check (
    (status <> 'draft') = (validated = tests)
    and (status <> 'draft') = (ready_at is not null)
    and (status = 'authorised' or amends is not null) = (authorised_at is not null)
  ),
  add constraint report_amendment_check check (
    (amends is null) = (amendment_reason is null)
    and (amends is null) = (amendment_started_at is null)
    and (amends is null) = (amendment_started_by is null)
    and (amends is null or (status <> 'authorised' and amends > 0 and char_length(amendment_reason) between 1 and 500))
  ),
  add constraint report_amender_fk foreign key (tenant_id, amendment_started_by) references platform.app_user (tenant_id, id);

grant update (amends, amendment_reason, amendment_started_at, amendment_started_by) on reporting.report to labos_app;

alter table reporting.report_version
  add column amendment_reason text,
  add constraint report_version_amendment_check check ((number = 1) = (amendment_reason is null));

-- A version changes only to be superseded.
grant update (status) on reporting.report_version to labos_app;

-- An amended version goes on its own to everyone who had the one it replaces: one automatic delivery
-- for each channel and number, still at most one each when the signing is heard twice.
drop index reporting.delivery_automatic_key;
create unique index delivery_automatic_key on reporting.delivery (tenant_id, version_id, channel, recipient)
  where requested_by is null;
