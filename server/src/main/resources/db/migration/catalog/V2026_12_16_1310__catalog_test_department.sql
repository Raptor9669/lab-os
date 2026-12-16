-- The department a test belongs to (ADR-047), which decides who may sign its reports. Every version
-- saved from now on names one; versions approved before have none, and their reports can't be signed
-- until the pathologist approves a version that does. The codes are platform's Department.
alter table catalog.test_version
  add column department text,
  add constraint test_version_department_known check (
    department is null
    or department in ('haematology', 'clinical_pathology', 'biochemistry', 'microbiology', 'histopathology', 'cytopathology')
  );
