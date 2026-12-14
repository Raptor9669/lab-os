-- Each lab's own tests, as its test list names them, and the base test each maps to
-- (REQ-CATL-002, REQ-CATL-003). A null base test on a proposed or approved mapping means the lab
-- test has none in the base catalogue.

create table catalog.test_mapping (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  lab_code       text not null,
  lab_name       text not null,
  status         text not null,
  base_test_code text references catalog.base_test (code),
  -- Suggested from an exact name match at import, rather than proposed by a person.
  suggested      boolean not null,
  proposed_by    uuid,
  proposed_at    timestamptz,
  reviewed_by    uuid,
  reviewed_at    timestamptz,
  review_note    text,
  version        integer not null,
  created_at     timestamptz not null,
  created_by     uuid,
  updated_at     timestamptz not null,
  updated_by     uuid,
  constraint test_mapping_tenant_id_key unique (tenant_id, id),
  constraint test_mapping_lab_code_key unique (tenant_id, lab_code),
  constraint test_mapping_lab_code_length check (char_length(lab_code) between 1 and 64),
  constraint test_mapping_lab_name_length check (char_length(lab_name) between 1 and 200),
  constraint test_mapping_status_known check (status in ('unmapped', 'proposed', 'approved', 'rejected')),
  constraint test_mapping_unmapped_has_no_test check (status <> 'unmapped' or base_test_code is null),
  constraint test_mapping_proposal check (status = 'unmapped' or proposed_at is not null),
  constraint test_mapping_review check ((status in ('approved', 'rejected')) = (reviewed_at is not null and reviewed_by is not null)),
  constraint test_mapping_rejection_reason check (status <> 'rejected' or review_note is not null),
  constraint test_mapping_version_positive check (version > 0)
);

select platform.enable_tenant_isolation('catalog.test_mapping');

create index test_mapping_status_idx on catalog.test_mapping (tenant_id, status, lab_code);
