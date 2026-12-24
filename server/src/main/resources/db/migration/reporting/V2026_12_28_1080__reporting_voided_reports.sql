-- A signed report that should never have been is voided (ADR-141): every version of it stands for
-- nothing from then on, with why, by whom and when. The report signed afterwards says it replaces
-- the voided one.
alter table reporting.report_version
  add column voided_at   timestamptz,
  add column voided_by   uuid,
  add column void_reason text,
  add column reissued    boolean not null default false,
  add constraint report_version_voided_by_fk
    foreign key (tenant_id, voided_by) references platform.app_user (tenant_id, id),
  drop constraint report_version_status_check,
  add constraint report_version_status_check check (status in ('authorised', 'superseded', 'voided')),
  add constraint report_version_voided_check check (
    (status = 'voided') = (voided_at is not null)
    and (voided_at is null) = (voided_by is null)
    and (voided_at is null) = (void_reason is null)
    and char_length(void_reason) between 1 and 500
  ),
  -- A first version follows nothing; any later one is an amendment, follows an interim, both when an
  -- amendment was signed as an interim, or is signed afresh after a voided one.
  drop constraint report_version_amendment_check,
  add constraint report_version_amendment_check check (
    (number = 1) = (amendment_reason is null and not follows_interim and not reissued)
    and not (reissued and (amendment_reason is not null or follows_interim))
  );

grant update (voided_at, voided_by, void_reason) on reporting.report_version to labos_app;
