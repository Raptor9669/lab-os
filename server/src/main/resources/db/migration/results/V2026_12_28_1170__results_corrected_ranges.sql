-- A reference range approved wrongly and then corrected (ADR-145): a signatory approves which results
-- are read against the corrected version's ranges. The test keeps the version it was measured by.

create table results.range_correction (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  -- The lab's test, and its version whose ranges the results are read against.
  test_id     uuid not null,
  version_id  uuid not null,
  reason      text not null,
  approved_at timestamptz not null,
  approved_by uuid not null,
  constraint range_correction_tenant_id_key unique (tenant_id, id),
  constraint range_correction_reason_length check (length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('results.range_correction');

alter table results.test_result
  -- The version whose ranges its values are read against; null for the one it was measured by.
  add column ranges_version_id uuid,
  add column range_correction_id uuid,
  -- Whether it was validated against the earlier ranges, and not read again yet.
  add column ranges_corrected boolean not null default false,
  add constraint test_result_range_correction_fk
    foreign key (tenant_id, range_correction_id) references results.range_correction (tenant_id, id),
  add constraint test_result_ranges_corrected_whole
    check ((ranges_version_id is null) = (range_correction_id is null) and (not ranges_corrected or ranges_version_id is not null));

grant update (ranges_version_id, range_correction_id, ranges_corrected) on results.test_result to labos_app;
