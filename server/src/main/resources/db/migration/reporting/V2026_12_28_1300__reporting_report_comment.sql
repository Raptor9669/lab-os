-- What a signatory writes on one patient's report (REQ-REPT-045, ADR-157), kept with who wrote it and
-- when, so a test validated after it has the comment read again before the report is signed.
alter table reporting.report
  add column comment      text,
  add column commented_at timestamptz,
  add column commented_by uuid,
  add constraint report_commented_by_fk foreign key (tenant_id, commented_by) references platform.app_user (tenant_id, id),
  add constraint report_comment_check check (
    (comment is null) = (commented_at is null)
    and (comment is null) = (commented_by is null)
    and char_length(comment) between 1 and 1000
  );

grant update (comment, commented_at, commented_by) on reporting.report to labos_app;
