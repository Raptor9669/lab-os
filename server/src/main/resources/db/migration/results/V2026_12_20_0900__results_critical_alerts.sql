-- Critical values and the call log (implementation guide §22.16, ADR-068): each revision keeps the
-- critical limits it was compared with; a critical value opens an alert, due within the lab's call
-- time, and each call about it is logged, never changed.

alter table results.result_revision
  add column range_critical_low  numeric,
  add column range_critical_high numeric,
  drop constraint result_revision_flag_check,
  add constraint result_revision_flag_check check (
    flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric', 'unit-mismatch',
      'abnormal', 'not-in-list')
  ),
  drop constraint result_revision_flagged,
  add constraint result_revision_flagged check (
    (unit is not null and flag in ('normal', 'low', 'high', 'critical-low', 'critical-high', 'no-range', 'not-numeric',
      'unit-mismatch'))
    or (unit is null and (flag is null or flag in ('normal', 'abnormal', 'not-in-list')))
  ),
  -- A critical limit is kept only with the range it belongs to.
  add constraint result_revision_critical_range check (
    (range_critical_low is null and range_critical_high is null) or range_low is not null or range_high is not null
  );

-- The lab's call time; a lab without a row has 30 minutes.
create table results.critical_policy (
  tenant_id           uuid primary key references platform.tenant (id),
  call_within_minutes integer not null,
  updated_at          timestamptz not null,
  updated_by          uuid not null,
  constraint critical_policy_minutes_check check (call_within_minutes between 5 and 240)
);

select platform.enable_tenant_isolation('results.critical_policy');
grant update (call_within_minutes, updated_at, updated_by) on results.critical_policy to labos_app;

-- An alert a test result's critical value opened: one open at a time for each test result.
create table results.critical_alert (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  test_result_id uuid not null,
  -- The result and revision whose critical value opened it.
  result_id      uuid not null,
  revision       integer not null,
  opened_at      timestamptz not null,
  due_at         timestamptz not null,
  closed_at      timestamptz,
  closed_as      text,
  constraint critical_alert_tenant_id_key unique (tenant_id, id),
  constraint critical_alert_test_result_fk foreign key (tenant_id, test_result_id)
    references results.test_result (tenant_id, id),
  constraint critical_alert_result_fk foreign key (tenant_id, result_id) references results.result (tenant_id, id),
  constraint critical_alert_revision_fk foreign key (result_id, revision) references results.result_revision (result_id, number),
  constraint critical_alert_due_check check (due_at > opened_at),
  constraint critical_alert_closed_as_check check (closed_as in ('called', 'replaced')),
  constraint critical_alert_closed check ((closed_at is null) = (closed_as is null) and (closed_at is null or closed_at >= opened_at))
);

select platform.enable_tenant_isolation('results.critical_alert');
grant update (closed_at, closed_as) on results.critical_alert to labos_app;

create unique index critical_alert_open_key on results.critical_alert (tenant_id, test_result_id) where closed_at is null;
create index critical_alert_board_idx on results.critical_alert (tenant_id, closed_at, due_at);

-- Each call about an alert. Never updated or deleted (REQ-RSLT-010).
create table results.critical_call (
  id        uuid primary key,
  tenant_id uuid not null references platform.tenant (id),
  alert_id  uuid not null,
  called_at timestamptz not null,
  called_by uuid not null,
  person    text not null,
  relation  text not null,
  phone     text not null,
  reached   boolean not null,
  read_back text,
  note      text,
  constraint critical_call_alert_fk foreign key (tenant_id, alert_id) references results.critical_alert (tenant_id, id),
  constraint critical_call_person_check check (length(person) between 1 and 100),
  constraint critical_call_relation_check check (relation in ('doctor', 'patient', 'relative', 'other')),
  constraint critical_call_phone_check check (phone ~ '^\+?[0-9][0-9 -]{2,19}$'),
  constraint critical_call_read_back check (reached = (read_back is not null) and length(read_back) between 1 and 500),
  constraint critical_call_note_check check (length(note) between 1 and 500)
);

select platform.enable_tenant_isolation('results.critical_call');

create index critical_call_alert_idx on results.critical_call (tenant_id, alert_id, called_at);
