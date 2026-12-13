-- Idempotency keys (implementation guide §7.2). Every POST that creates something carries an
-- Idempotency-Key header. The server stores the key, a hash of the request and the response for
-- 72 hours, in the same transaction as the work, so a retry or double-click never repeats it.

create table platform.idempotency_key (
  tenant_id       uuid not null references platform.tenant (id),
  idempotency_key uuid not null,
  operation       text not null,
  request_hash    bytea not null,
  response_status integer not null,
  response_body   jsonb not null,
  created_at      timestamptz not null,
  expires_at      timestamptz not null,
  primary key (tenant_id, idempotency_key),
  constraint idempotency_key_request_hash_length check (octet_length(request_hash) = 32),
  constraint idempotency_key_status_range check (response_status between 200 and 299)
);
select platform.enable_tenant_isolation('platform.idempotency_key');

create index idempotency_key_expiry_idx on platform.idempotency_key (tenant_id, expires_at);

-- Expired keys are removed by a job, so deleting is part of this table's design.
grant delete on platform.idempotency_key to labos_app;
