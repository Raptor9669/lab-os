-- Ways back from a mistake (ADR-141).
--
-- A visit made on the wrong patient moves to the right one (REQ-ORDR-022): the visit's row names the
-- patient it is for, so it changes, and each move keeps who it was for, why, by whom and when.
create table orders.visit_move (
  id                  uuid primary key,
  tenant_id           uuid not null references platform.tenant (id),
  visit_id            uuid not null,
  from_patient_id     uuid not null,
  from_patient_number text not null,
  to_patient_id       uuid not null,
  reason              text not null,
  moved_at            timestamptz not null,
  moved_by            uuid not null,
  constraint visit_move_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint visit_move_by_fk foreign key (tenant_id, moved_by) references platform.app_user (tenant_id, id),
  constraint visit_move_two_patients check (from_patient_id <> to_patient_id),
  constraint visit_move_reason_check check (char_length(reason) between 1 and 500)
);
select platform.enable_tenant_isolation('orders.visit_move');

create index visit_move_visit_idx on orders.visit_move (tenant_id, visit_id, moved_at);

revoke update on orders.visit_move from labos_app;
grant update (patient_id, patient_number) on orders.visit to labos_app;

-- An amendment may withdraw a test its signed report carried (REQ-REPT-039): the report's later
-- versions print that it was withdrawn, and why.
alter table orders.item_cancellation
  add column withdrawn boolean not null default false,
  drop constraint item_cancellation_previous_check,
  add constraint item_cancellation_previous_check check (
    previous_status in ('ordered', 'in_process', 'sent_out', 'result_received', 'resulted', 'technically_validated')
    or (withdrawn and previous_status in ('authorised', 'released', 'delivered'))
  );
