-- Interim reports (plan §3.5, ADR-076). A signatory signs a draft report, with some of its tests
-- still to come, as an interim version; the report keeps following its results, and the version
-- signed next follows the interim and supersedes it. A report amended while it follows an interim
-- replaces the interim with its next version (ADR-073).

alter table reporting.report
  add column interim_version integer,
  drop constraint report_ready_check,
  add constraint report_ready_check check (
    (status <> 'draft') = (validated = tests)
    and (status <> 'draft') = (ready_at is not null)
    and (status = 'authorised' or amends is not null or interim_version is not null) = (authorised_at is not null)
  ),
  add constraint report_interim_check check (
    interim_version is null or (interim_version > 0 and status <> 'authorised' and amends is null)
  );

grant update (interim_version) on reporting.report to labos_app;

-- A first version is neither an amendment nor follows an interim; any later one is one or the other.
alter table reporting.report_version
  add column interim         boolean not null default false,
  add column follows_interim boolean not null default false,
  drop constraint report_version_amendment_check,
  add constraint report_version_amendment_check check (
    (number = 1) = (amendment_reason is null and not follows_interim)
    and not (amendment_reason is not null and follows_interim)
    and not (amendment_reason is not null and interim)
  );
