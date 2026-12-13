-- The append-only, hash-chained audit trail (implementation guide §6.6; plan §6.1 principle 8).
--
-- Use cases insert events in the same transaction as the change. A background job seals each
-- tenant's events in ID order: it gives each the next seq and sets
--   hash = SHA-256(prev_hash || RFC 8785 canonical JSON of the event).
-- A daily job writes each tenant's latest seq and hash to write-once storage (the anchors), so a
-- verifier can prove that no sealed event was changed, removed or reordered.

create table platform.audit_event (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  occurred_at timestamptz not null,
  actor_type  text not null,
  actor_id    uuid,
  purpose     text,
  action      text not null,
  entity_type text not null,
  entity_id   uuid,
  site_id     uuid,
  device_id   uuid,
  -- IDs and hashes only, never clinical values or patient details.
  detail      jsonb not null,
  seq         bigint,
  prev_hash   bytea,
  hash        bytea,
  constraint audit_event_actor_type_check check (actor_type in ('user', 'support', 'system', 'device')),
  constraint audit_event_action_format check (action ~ '^[a-z][a-z0-9-]*(\.[a-z][a-z0-9-]*)+$'),
  constraint audit_event_detail_object check (jsonb_typeof(detail) = 'object'),
  constraint audit_event_sealing check (
    (seq is null and prev_hash is null and hash is null)
    or (seq is not null and hash is not null and octet_length(hash) = 32
        and (prev_hash is null) = (seq = 1))
  )
);
select platform.enable_tenant_isolation('platform.audit_event');

create unique index audit_event_seq_key on platform.audit_event (tenant_id, seq);
create index audit_event_unsealed_idx on platform.audit_event (tenant_id, id) where seq is null;
create index audit_event_entity_idx on platform.audit_event (tenant_id, entity_type, entity_id);

-- Events may be inserted, and sealed exactly once. Nothing else may change or remove them.
-- Deletion at the end of the retention period will get its own role and an explicit exception.
create function platform.audit_event_append_only() returns trigger
  language plpgsql
as $$
begin
  if tg_op in ('DELETE', 'TRUNCATE') then
    raise exception 'audit events cannot be deleted' using errcode = 'insufficient_privilege';
  end if;
  if old.seq is not null then
    raise exception 'sealed audit events cannot change' using errcode = 'insufficient_privilege';
  end if;
  if new.seq is null then
    raise exception 'an update to an audit event may only seal it' using errcode = 'insufficient_privilege';
  end if;
  if (new.id, new.tenant_id, new.occurred_at, new.actor_type, new.actor_id, new.purpose, new.action,
      new.entity_type, new.entity_id, new.site_id, new.device_id, new.detail)
     is distinct from
     (old.id, old.tenant_id, old.occurred_at, old.actor_type, old.actor_id, old.purpose, old.action,
      old.entity_type, old.entity_id, old.site_id, old.device_id, old.detail) then
    raise exception 'sealing may not change an audit event''s content' using errcode = 'insufficient_privilege';
  end if;
  return new;
end
$$;

create trigger audit_event_append_only
  before update or delete on platform.audit_event
  for each row execute function platform.audit_event_append_only();

create trigger audit_event_no_truncate
  before truncate on platform.audit_event
  for each statement execute function platform.audit_event_append_only();

-- The head of each tenant's chain. The sealer locks this row, so two servers never seal the same
-- tenant at once, and reads the previous hash from it instead of scanning the chain.
create table platform.audit_chain (
  tenant_id  uuid primary key references platform.tenant (id),
  last_seq   bigint not null,
  last_hash  bytea not null,
  sealed_at  timestamptz not null,
  constraint audit_chain_hash_length check (octet_length(last_hash) = 32)
);
select platform.enable_tenant_isolation('platform.audit_chain');

-- Each daily anchor: the chain head written to write-once storage, and where it was written.
create table platform.audit_anchor (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  seq         bigint not null,
  hash        bytea not null,
  anchored_at timestamptz not null,
  location    text not null,
  constraint audit_anchor_seq_key unique (tenant_id, seq),
  constraint audit_anchor_hash_length check (octet_length(hash) = 32)
);
select platform.enable_tenant_isolation('platform.audit_anchor');
