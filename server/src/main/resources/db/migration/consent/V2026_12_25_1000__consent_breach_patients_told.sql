-- A patient on an incident's list is told when the provider takes their message, not when the
-- message is queued. One whose message fails for good is unreachable, like one without a number,
-- and the lab records that it told the unreachable ones another way (REQ-CONS-009).

alter table consent.breach_recipient
  drop constraint breach_recipient_status_known,
  drop constraint breach_recipient_told_whole,
  add constraint breach_recipient_status_known
    check (status in ('waiting', 'queued', 'told', 'unreachable', 'told_otherwise', 'held')),
  add constraint breach_recipient_told_whole check (
    case status
      when 'queued' then message_id is not null and sent_at is null
      when 'told' then message_id is not null and sent_at is not null
      when 'told_otherwise' then sent_at is not null
      else sent_at is null
    end
  );

-- Finding the patient a sent or failed message was for.
create index breach_recipient_message_idx on consent.breach_recipient (tenant_id, message_id) where status = 'queued';

create or replace function consent.breach_recipient_told_once() returns trigger
  language plpgsql
  as $$
begin
  if not ((old.status = 'waiting' and new.status in ('queued', 'unreachable'))
       or (old.status = 'queued' and new.status in ('told', 'unreachable'))
       or (old.status = 'unreachable' and new.status = 'told_otherwise')) then
    raise exception 'breach recipient % cannot go from % to %', old.id, old.status, new.status
      using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

-- The timeline says when the lab told the unreachable patients another way, how, and how many.
alter table consent.breach_event
  drop constraint breach_event_kind_known,
  drop constraint breach_event_note_whole,
  drop constraint breach_event_count_whole,
  add constraint breach_event_kind_known
    check (kind in ('reported', 'assessed', 'note', 'cert_in_reported', 'board_intimated', 'board_extended',
                    'board_reported', 'patients_added', 'patients_told_otherwise', 'closed')),
  add constraint breach_event_note_whole check ((kind in ('note', 'patients_told_otherwise')) = (note is not null)),
  add constraint breach_event_count_whole
    check ((kind in ('patients_added', 'patients_told_otherwise')) = (count is not null));
