-- Support sessions (guide §8.5, ADR-089): an operator's request to see one lab, which its lab admin
-- approves or refuses. An approved session runs from its approval for the minutes requested, or
-- until someone ends it. The single-use entry code is kept only as its hash, for 60 seconds.
create table saas.support_session (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  operator_id      uuid not null,
  operator_name    text not null,
  scope            text not null,
  reason           text not null,
  minutes          integer not null,
  requested_at     timestamptz not null,
  status           text not null,
  decided_at       timestamptz,
  decided_by       uuid,
  ends_at          timestamptz,
  ended_at         timestamptz,
  ended_by_type    text,
  ended_by         uuid,
  entry_hash       bytea,
  entry_expires_at timestamptz,
  constraint support_session_operator_name_check check (length(btrim(operator_name)) between 1 and 100),
  -- The configuration scope comes once configuration use cases record a support actor (ADR-089).
  constraint support_session_scope_check check (scope in ('read-only')),
  constraint support_session_reason_check check (length(btrim(reason)) between 1 and 500),
  constraint support_session_minutes_check check (minutes between 15 and 240),
  constraint support_session_status_check check (status in ('requested', 'approved', 'refused', 'withdrawn', 'ended')),
  constraint support_session_decided check (
    (status in ('requested', 'withdrawn')) = (decided_at is null)
    and (decided_at is null or decided_at >= requested_at)
  ),
  constraint support_session_window check (
    (status in ('approved', 'ended')) = (ends_at is not null)
    and (ends_at is null or ends_at = decided_at + make_interval(mins => minutes))
  ),
  constraint support_session_ended check (
    (status in ('ended', 'withdrawn')) = (ended_at is not null)
    and (ended_at is null) = (ended_by_type is null)
    and (ended_by_type is null or ended_by_type in ('user', 'operator', 'system'))
    and (ended_by_type = 'system') = (ended_by is null and ended_by_type is not null)
  ),
  constraint support_session_entry_whole check ((entry_hash is null) = (entry_expires_at is null))
);
select platform.enable_tenant_isolation('saas.support_session');

create index support_session_requested_idx on saas.support_session (tenant_id, requested_at desc);

-- What was recorded stays: only the decision, the end and the entry code change, each from the state before it.
create function saas.support_session_moves_forward() returns trigger
  language plpgsql
  as $$
begin
  if (new.id, new.tenant_id, new.operator_id, new.operator_name, new.scope, new.reason, new.minutes, new.requested_at)
      is distinct from (old.id, old.tenant_id, old.operator_id, old.operator_name, old.scope, old.reason, old.minutes, old.requested_at)
    or old.status in ('refused', 'withdrawn', 'ended') and new.status is distinct from old.status
    or old.status = 'approved' and new.status not in ('approved', 'ended')
    or old.decided_at is not null and (new.decided_at, new.decided_by) is distinct from (old.decided_at, old.decided_by) then
    raise exception 'support session % keeps what was recorded', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger support_session_moves_forward
  before update on saas.support_session
  for each row execute function saas.support_session_moves_forward();
