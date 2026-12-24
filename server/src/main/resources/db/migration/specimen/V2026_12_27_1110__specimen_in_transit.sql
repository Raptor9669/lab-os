-- A collected sample is sent to the lab at a temperature (plan §3.2, plan §3.3, ADR-111), and is in
-- transit until the lab receives it. A sample taken where it is tested is received without it.
alter table specimen.specimen
  add column sent_at           timestamptz,
  add column sent_by           uuid,
  add column sent_temperature  text,
  drop constraint specimen_status_known,
  add constraint specimen_status_known check (
    status in ('labelled', 'collected', 'in-transit', 'received', 'accepted', 'rejected', 'stored', 'disposed')
  ),
  drop constraint specimen_received,
  add constraint specimen_received check ((received_at is null) = (status in ('labelled', 'collected', 'in-transit'))),
  add constraint specimen_sent check (
    case
      when status in ('labelled', 'collected') then sent_at is null
      when status = 'in-transit' then sent_at is not null
      else true
    end
  ),
  add constraint specimen_sent_at_temperature check (
    (sent_at is null) = (sent_temperature is null) and sent_temperature in ('room', 'fridge', 'frozen')
  ),
  add constraint specimen_sent_in_order check (sent_at >= collected_at and received_at >= sent_at);

grant update (sent_at, sent_by, sent_temperature) on specimen.specimen to labos_app;

-- Sending never changes once recorded, like every other step (REQ-SPEC-003).
create or replace function specimen.specimen_steps_never_change() returns trigger
  language plpgsql
  as $$
begin
  if (old.collected_at is not null and (new.collected_at, new.collected_by) is distinct from (old.collected_at, old.collected_by))
    or (old.sent_at is not null
      and (new.sent_at, new.sent_by, new.sent_temperature) is distinct from (old.sent_at, old.sent_by, old.sent_temperature))
    or (old.received_at is not null and (new.received_at, new.received_by) is distinct from (old.received_at, old.received_by))
    or (old.accepted_at is not null and (new.accepted_at, new.accepted_by) is distinct from (old.accepted_at, old.accepted_by)) then
    raise exception 'sample % keeps the steps recorded for it', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
