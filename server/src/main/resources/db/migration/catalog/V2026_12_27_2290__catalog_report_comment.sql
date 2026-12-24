-- The comment every report of a test prints under its values, such as how to read them, with where it
-- comes from (REQ-CATL-019, ADR-131). Part of the version, so the pathologist approves it. Null: none.
alter table catalog.test_version
  add column report_comment        text,
  add column report_comment_source text,
  add constraint test_version_report_comment_sourced
    check ((report_comment is null) = (report_comment_source is null)),
  add constraint test_version_report_comment_size
    check (length(report_comment) between 1 and 1000 and length(report_comment_source) between 1 and 200);
