-- Rejection and recollection (ADR-063): a received sample is rejected for a coded reason, which
-- opens a task to recollect it, under a new sample ID, or to close it with a note.

alter table specimen.specimen drop constraint specimen_status_known;
alter table specimen.specimen add constraint specimen_status_known
  check (status in ('labelled', 'collected', 'received', 'accepted', 'rejected'));

create table specimen.rejection (
  tenant_id      uuid not null references platform.tenant (id),
  -- The rejected sample, rejected once.
  specimen_id    uuid not null,
  reason         text not null,
  note           text,
  rejected_at    timestamptz not null,
  rejected_by    uuid,
  -- The recollection task: open until the sample is recollected or the task closed, then never again.
  task_status    text not null,
  -- The sample recollected for it, once recollected.
  recollected_as uuid,
  -- Why the task was closed without one, once closed.
  closing_note   text,
  settled_at     timestamptz,
  settled_by     uuid,
  constraint rejection_pkey primary key (tenant_id, specimen_id),
  constraint rejection_specimen_fk foreign key (tenant_id, specimen_id) references specimen.specimen (tenant_id, id),
  constraint rejection_recollected_fk foreign key (tenant_id, recollected_as) references specimen.specimen (tenant_id, id),
  constraint rejection_recollected_key unique (tenant_id, recollected_as),
  constraint rejection_reason_known
    check (reason in ('label', 'haemolysed', 'clotted', 'insufficient', 'wrong-tube', 'leaked', 'past-stability')),
  constraint rejection_note_size check (char_length(note) between 1 and 500),
  constraint rejection_task_status_known check (task_status in ('open', 'recollected', 'closed')),
  constraint rejection_task_settled check (
    (task_status = 'open' and recollected_as is null and closing_note is null and settled_at is null)
    or (task_status = 'recollected' and recollected_as is not null and closing_note is null and settled_at >= rejected_at)
    or (task_status = 'closed' and recollected_as is null and char_length(closing_note) between 1 and 500
      and settled_at >= rejected_at)
  )
);

select platform.enable_tenant_isolation('specimen.rejection');
grant update (task_status, recollected_as, closing_note, settled_at, settled_by) on specimen.rejection to labos_app;

-- The desk's open tasks, oldest first.
create index rejection_open_idx on specimen.rejection (tenant_id, rejected_at) where task_status = 'open';

-- Samples received in a period, for the rejection rate.
create index specimen_received_idx on specimen.specimen (tenant_id, received_at) where received_at is not null;

-- A task, once settled, stays as it was settled.
create function specimen.rejection_settles_once() returns trigger
  language plpgsql
  as $$
begin
  if old.task_status <> 'open'
    or (new.reason, new.note, new.rejected_at, new.rejected_by) is distinct from (old.reason, old.note, old.rejected_at, old.rejected_by) then
    raise exception 'rejection of sample % keeps what was recorded', old.specimen_id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger rejection_settles_once
  before update on specimen.rejection
  for each row execute function specimen.rejection_settles_once();
