-- The message that asks a patient back for a new sample (ADR-087): one for a recollection task,
-- sent from the open task, with its channel, its message and when and by whom it was sent.

alter table specimen.rejection
  add column message_channel text,
  add column message_id      uuid,
  add column messaged_at     timestamptz,
  add column messaged_by     uuid,
  add constraint rejection_message_channel_known check (message_channel in ('sms', 'whatsapp')),
  add constraint rejection_message_whole check (
    (message_channel is null) = (message_id is null)
    and (message_channel is null) = (messaged_at is null)
    and (messaged_at is null or messaged_at >= rejected_at)
  );

grant update (message_channel, message_id, messaged_at, messaged_by) on specimen.rejection to labos_app;

-- A task sends one message, and keeps the record of it.
create function specimen.rejection_messages_once() returns trigger
  language plpgsql
  as $$
begin
  if old.message_id is not null
    and (new.message_channel, new.message_id, new.messaged_at, new.messaged_by)
      is distinct from (old.message_channel, old.message_id, old.messaged_at, old.messaged_by) then
    raise exception 'rejection of sample % keeps the message it sent', old.specimen_id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger rejection_messages_once
  before update on specimen.rejection
  for each row execute function specimen.rejection_messages_once();
