-- A validated test reopened, before its report is signed (ADR-101) or for a signed report's
-- amendment (ADR-073): why, who asked, when, and who had validated it, so the bench sees why the
-- test is back.

create table results.test_reopening (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  test_result_id uuid not null,
  reason         text not null,
  reopened_by    uuid not null,
  reopened_at    timestamptz not null,
  validated_by   uuid not null,
  validated_at   timestamptz not null,
  constraint test_reopening_test_fk foreign key (tenant_id, test_result_id) references results.test_result (tenant_id, id),
  constraint test_reopening_by_fk foreign key (tenant_id, reopened_by) references platform.app_user (tenant_id, id),
  constraint test_reopening_reason_check check (char_length(reason) between 1 and 500)
);

select platform.enable_tenant_isolation('results.test_reopening');

create index test_reopening_test_idx on results.test_reopening (tenant_id, test_result_id, reopened_at);
