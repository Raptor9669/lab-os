-- A signed version whose results were read against a reference range since corrected (ADR-145).

alter table reporting.outdated_version
  add column reference_ranges boolean not null default false;

grant update (reference_ranges) on reporting.outdated_version to labos_app;

drop index reporting.outdated_version_waiting;
create index outdated_version_waiting on reporting.outdated_version (tenant_id, found_at)
  where kept_at is null and (patient_details or earlier_results or reference_ranges);
