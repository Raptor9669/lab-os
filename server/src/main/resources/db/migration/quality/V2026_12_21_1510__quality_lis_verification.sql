-- LIS verification (REQ-QUAL-009, REQ-QUAL-010, ADR-085): each run, kept as it was found, and each
-- value it compared. Test results, tests and analyzers are other modules', so they have no foreign
-- key here.

-- A verification of a site over a period: what it concluded, and its review.
create table quality.lis_verification (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  site_id      uuid not null,
  period_from  date not null,
  period_until date not null,
  outcome      text not null,
  test_types   integer not null,
  compared     integer not null,
  mismatched   integer not null,
  not_printed  integer not null,
  created_at   timestamptz not null,
  created_by   uuid not null,
  reviewed_at  timestamptz,
  reviewed_by  uuid,
  review_note  text,
  version      integer not null,
  constraint lis_verification_tenant_id_key unique (tenant_id, id),
  constraint lis_verification_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint lis_verification_period_check check (period_until >= period_from and period_until - period_from < 366),
  constraint lis_verification_outcome_check check (outcome in ('passed', 'failed', 'too-few-tests')),
  constraint lis_verification_counts_check check (
    test_types >= 0 and compared >= 0 and mismatched >= 0 and not_printed >= 0 and mismatched <= compared
  ),
  constraint lis_verification_reviewed check (
    (reviewed_at is null) = (reviewed_by is null) and (reviewed_at is not null or review_note is null)
  ),
  constraint lis_verification_note_check check (length(review_note) between 1 and 2000),
  -- A failed run is reviewed only with what was found and done.
  constraint lis_verification_failed_note check (outcome <> 'failed' or reviewed_at is null or review_note is not null),
  constraint lis_verification_version_check check (version > 0)
);

select platform.enable_tenant_isolation('quality.lis_verification');
grant update (reviewed_at, reviewed_by, review_note, version) on quality.lis_verification to labos_app;

create index lis_verification_site_idx on quality.lis_verification (tenant_id, site_id, created_at desc);

-- A value a verification compared: the analyzer's, as its message carried it; the one results stored
-- and reported; and the one the last signed version printed. Never changed.
create table quality.lis_verification_value (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  verification_id uuid not null,
  line            integer not null,
  test_result_id  uuid not null,
  test_id         uuid not null,
  test_code       text not null,
  test_name       text not null,
  sample_id       text not null,
  validated_at    timestamptz not null,
  parameter_code  text not null,
  parameter_name  text not null,
  analyzer_id     uuid not null,
  analyzer_value  text,
  analyzer_units  text,
  received_at     timestamptz,
  stored_value    text not null,
  reported_value  text not null,
  stored_unit     text,
  report_version  integer,
  signed_at       timestamptz,
  printed_value   text,
  printed_unit    text,
  outcome         text not null,
  constraint lis_verification_value_line_key unique (tenant_id, verification_id, line),
  constraint lis_verification_value_verification_fk foreign key (tenant_id, verification_id)
    references quality.lis_verification (tenant_id, id),
  constraint lis_verification_value_line_check check (line > 0),
  constraint lis_verification_value_analyzer check (
    (analyzer_value is null) = (analyzer_units is null) and (analyzer_value is null) = (received_at is null)
  ),
  -- A version that printed the test without the value leaves the printed value empty: a mismatch.
  constraint lis_verification_value_printed check (
    (report_version is null) = (signed_at is null) and (printed_value is null) = (printed_unit is null)
    and (printed_value is null or report_version is not null)
  ),
  constraint lis_verification_value_outcome_check check (outcome in ('match', 'mismatch', 'not-printed')),
  -- A value stored other than as the analyzer sent it is a mismatch, printed or not.
  constraint lis_verification_value_not_printed check (
    (outcome <> 'not-printed' or report_version is null) and (outcome <> 'match' or report_version is not null)
  )
);

select platform.enable_tenant_isolation('quality.lis_verification_value');
