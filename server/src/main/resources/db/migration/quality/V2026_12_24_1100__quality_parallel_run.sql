-- The parallel-run comparison (REQ-QUAL-011, REQ-QUAL-012, ADR-094): each comparison of the old
-- LIS's export with Lab OS's values, kept as it was found, and each difference it found, with its
-- explanation. Samples and tests are other modules', so they have no foreign key here.

create table quality.parallel_run (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  rows        integer not null,
  samples     integer not null,
  matched     integer not null,
  differences integer not null,
  created_at  timestamptz not null,
  created_by  uuid not null,
  constraint parallel_run_tenant_id_key unique (tenant_id, id),
  constraint parallel_run_counts_check check (
    rows between 1 and 20000 and samples between 1 and rows and matched between 0 and rows and differences >= 0
  )
);
select platform.enable_tenant_isolation('quality.parallel_run');

create index parallel_run_latest_idx on quality.parallel_run (tenant_id, created_at desc);

-- A difference a comparison found. A sensitive test's values are never copied (ADR-079).
create table quality.parallel_run_difference (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  run_id         uuid not null,
  line           integer not null,
  sample_id      text not null,
  test_code      text not null,
  parameter_code text,
  kind           text not null,
  earlier_text   text,
  lab_os_text    text,
  explanation    text,
  explained_at   timestamptz,
  explained_by   uuid,
  constraint parallel_run_difference_run_fk foreign key (tenant_id, run_id) references quality.parallel_run (tenant_id, id),
  constraint parallel_run_difference_line_key unique (run_id, line),
  constraint parallel_run_difference_kind_check check (
    kind in ('not-in-lab-os', 'not-in-earlier-system', 'not-validated', 'value', 'unit', 'flag', 'range')
  ),
  constraint parallel_run_difference_parameter check (kind = 'not-validated' or parameter_code is not null),
  constraint parallel_run_difference_text_check check (
    (earlier_text is null or length(earlier_text) <= 200) and (lab_os_text is null or length(lab_os_text) <= 200)
  ),
  constraint parallel_run_difference_explained check (
    (explained_at is null) = (explained_by is null) and (explained_at is null) = (explanation is null)
  ),
  constraint parallel_run_difference_explanation_check check (length(btrim(explanation)) between 1 and 500)
);
select platform.enable_tenant_isolation('quality.parallel_run_difference');
grant update (explanation, explained_at, explained_by) on quality.parallel_run_difference to labos_app;

create index parallel_run_difference_unexplained_idx on quality.parallel_run_difference (tenant_id, run_id, line)
  where explained_at is null;

-- An explanation is given once, and never changed.
create function quality.parallel_run_difference_explained_once() returns trigger
  language plpgsql
  as $$
begin
  if old.explained_at is not null then
    raise exception 'parallel-run difference % is explained already', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger parallel_run_difference_explained_once
  before update on quality.parallel_run_difference
  for each row execute function quality.parallel_run_difference_explained_once();
