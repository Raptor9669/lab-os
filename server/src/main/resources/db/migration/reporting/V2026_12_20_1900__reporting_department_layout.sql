-- How a report lays out its departments (implementation guide §10.2, ADR-078): its tests together in
-- the order they were ordered, under a heading for each department, or each department on its own page.
alter table reporting.report_settings
  add column departments text not null default 'together',
  add constraint report_settings_departments_check check (departments in ('together', 'headed', 'own-page'));

grant update (departments) on reporting.report_settings to labos_app;
