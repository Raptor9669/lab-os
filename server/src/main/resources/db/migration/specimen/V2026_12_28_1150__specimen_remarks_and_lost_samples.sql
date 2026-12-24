-- Samples accepted with remarks, and samples lost or broken before the lab received them (ADR-145).

alter table specimen.specimen
  add column accepted_remarks text[] not null default '{}',
  add constraint specimen_accepted_remarks_known check (
    accepted_remarks <@ array['haemolysed', 'lipaemic', 'icteric', 'low-volume', 'past-stability']::text[]
  ),
  add constraint specimen_remarks_once_accepted check (accepted_at is not null or accepted_remarks = '{}'),
  -- A sample rejected as lost or broken may never have been received.
  drop constraint specimen_received,
  add constraint specimen_received check (
    case
      when status in ('labelled', 'collected', 'in-transit') then received_at is null
      when status in ('rejected', 'disposed') then received_at is not null or accepted_at is null
      else received_at is not null
    end
  );

grant update (accepted_remarks) on specimen.specimen to labos_app;

alter table specimen.rejection
  drop constraint rejection_reason_known,
  add constraint rejection_reason_known check (
    reason in ('label', 'haemolysed', 'clotted', 'insufficient', 'wrong-tube', 'leaked', 'past-stability', 'lost')
  );

create or replace function specimen.specimen_steps_never_change() returns trigger
  language plpgsql
  as $$
begin
  if (old.collected_at is not null and (new.collected_at, new.collected_by) is distinct from (old.collected_at, old.collected_by))
    or (old.sent_at is not null
      and (new.sent_at, new.sent_by, new.sent_temperature) is distinct from (old.sent_at, old.sent_by, old.sent_temperature))
    or (old.received_at is not null and (new.received_at, new.received_by) is distinct from (old.received_at, old.received_by))
    or (old.accepted_at is not null
      and (new.accepted_at, new.accepted_by, new.accepted_remarks)
        is distinct from (old.accepted_at, old.accepted_by, old.accepted_remarks)) then
    raise exception 'sample % keeps the steps recorded for it', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
