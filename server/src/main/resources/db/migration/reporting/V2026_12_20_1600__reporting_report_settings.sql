-- How the lab's reports print (implementation guide §10.2): for now, how many of the patient's
-- earlier results of each test a report shows beside the current one, a cumulative report
-- (ADR-075). A lab without a row has the defaults: none.
create table reporting.report_settings (
  tenant_id       uuid primary key references platform.tenant (id),
  earlier_results integer not null,
  updated_at      timestamptz not null,
  updated_by      uuid not null,
  version         integer not null,
  constraint report_settings_updater_fk foreign key (tenant_id, updated_by) references platform.app_user (tenant_id, id),
  constraint report_settings_earlier_results_check check (earlier_results between 0 and 3),
  constraint report_settings_version_check check (version > 0)
);

select platform.enable_tenant_isolation('reporting.report_settings');
grant update (earlier_results, updated_at, updated_by, version) on reporting.report_settings to labos_app;
