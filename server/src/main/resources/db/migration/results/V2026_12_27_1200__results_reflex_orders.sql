-- Reflex tests (implementation guide §22.16, ADR-112): a test a validated value called for, by a rule
-- of its test's version, waiting for a signatory to add it to the visit or not.
create table results.reflex_order (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  -- The validated test whose value called for it, and that value's revision.
  test_result_id uuid not null,
  result_id      uuid not null,
  revision       integer not null,
  site_id        uuid not null,
  visit_id       uuid not null,
  -- The parameter the rule is on, whose rule for the test says why.
  parameter_code text not null,
  -- The lab's test to add.
  test_id        uuid not null,
  status         text not null,
  proposed_at    timestamptz not null,
  decided_at     timestamptz,
  -- Null when its value was withdrawn by the system, as its test was cancelled.
  decided_by     uuid,
  -- Why it was declined.
  note           text,
  -- The item added to the visit, once approved.
  order_item_id  uuid,
  version        integer not null,
  constraint reflex_order_tenant_id_key unique (tenant_id, id),
  constraint reflex_order_test_result_fk foreign key (tenant_id, test_result_id)
    references results.test_result (tenant_id, id),
  constraint reflex_order_revision_fk foreign key (result_id, revision) references results.result_revision (result_id, number),
  constraint reflex_order_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint reflex_order_status_check check (status in ('proposed', 'approved', 'declined', 'withdrawn')),
  constraint reflex_order_decided check (
    (status = 'proposed') = (decided_at is null)
    and (status <> 'proposed' or decided_by is null)
    and (status not in ('approved', 'declined') or decided_by is not null)
  ),
  constraint reflex_order_note check (
    (status = 'declined') = (note is not null) and (note is null or length(note) between 1 and 500)
  ),
  constraint reflex_order_item check ((status = 'approved') = (order_item_id is not null)),
  constraint reflex_order_version_check check (version > 0)
);

select platform.enable_tenant_isolation('results.reflex_order');
grant update (status, decided_at, decided_by, note, order_item_id, version) on results.reflex_order to labos_app;

-- A visit waits on one decision about a test at a time.
create unique index reflex_order_open_key on results.reflex_order (tenant_id, visit_id, test_id) where status = 'proposed';
create index reflex_order_waiting_idx on results.reflex_order (tenant_id, site_id, proposed_at) where status = 'proposed';
create index reflex_order_test_result_idx on results.reflex_order (tenant_id, test_result_id);
