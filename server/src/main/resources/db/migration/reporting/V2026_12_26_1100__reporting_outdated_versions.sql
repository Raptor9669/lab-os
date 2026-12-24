-- Signed versions that no longer say what the lab's records say (REQ-REPT-033, ADR-103, ADR-059):
-- the patient's name, sex or birth date was corrected after signing, or an undone merge took back a
-- record whose earlier results the version shows. A signatory amends the report, or keeps it as
-- signed with a reason. A version that says the same again, since the correction was itself
-- corrected or the records merged again, has neither reason and isn't listed.
create table reporting.outdated_version (
  version_id      uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  patient_details boolean not null,
  earlier_results boolean not null,
  -- When what it says last stopped being what the records say.
  found_at        timestamptz not null,
  kept_at         timestamptz,
  kept_by         uuid,
  kept_reason     text,
  version         integer not null default 1,
  constraint outdated_version_version_fk foreign key (tenant_id, version_id) references reporting.report_version (tenant_id, id),
  constraint outdated_version_kept_reason_length check (length(kept_reason) between 1 and 500),
  constraint outdated_version_kept_whole
    check ((kept_at is null) = (kept_by is null) and (kept_at is null) = (kept_reason is null))
);

select platform.enable_tenant_isolation('reporting.outdated_version');
grant update (patient_details, earlier_results, found_at, kept_at, kept_by, kept_reason, version)
  on reporting.outdated_version to labos_app;

create index outdated_version_waiting on reporting.outdated_version (tenant_id, found_at)
  where kept_at is null and (patient_details or earlier_results);
