-- A value an analyzer sent for a result after its test was validated (REQ-RSLT-019). A validated
-- value is never changed, so the late one is kept beside it for a person to act on: it is shown
-- on the test, and the test is corrected through an amendment when the late value is the right one.

create table results.late_value (
  tenant_id            uuid not null references platform.tenant (id),
  instrument_result_id uuid not null,
  result_id            uuid not null,
  value                text not null,
  analyzer_id          uuid not null,
  analyzer_units       text not null,
  analyzer_flags       text not null,
  received_at          timestamptz not null,
  constraint late_value_pkey primary key (instrument_result_id),
  constraint late_value_result_fk foreign key (tenant_id, result_id) references results.result (tenant_id, id),
  constraint late_value_value_check check (length(value) between 1 and 200)
);

select platform.enable_tenant_isolation('results.late_value');

create index late_value_result_idx on results.late_value (tenant_id, result_id);
