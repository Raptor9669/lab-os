-- Tenant exports (guide §22.4, ADR-091): the lab admin's request for the lab's whole record, which a
-- task prepares as a zip in the exports store. A ready export can be downloaded for 7 days, then a
-- task deletes its file and marks it expired. Only one export is prepared at a time.
create table saas.tenant_export (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  requested_at timestamptz not null,
  requested_by uuid not null,
  status       text not null,
  ready_at     timestamptz,
  expires_at   timestamptz,
  file_name    text,
  size_bytes   bigint,
  sha256       bytea,
  files        integer,
  rows         bigint,
  failed_at    timestamptz,
  expired_at   timestamptz,
  constraint tenant_export_status_check check (status in ('preparing', 'ready', 'failed', 'expired')),
  constraint tenant_export_ready check (
    (status in ('ready', 'expired')) = (ready_at is not null)
    and (ready_at is null) = (expires_at is null)
    and (ready_at is null) = (file_name is null)
    and (ready_at is null) = (size_bytes is null)
    and (ready_at is null) = (sha256 is null)
    and (ready_at is null) = (files is null)
    and (ready_at is null) = (rows is null)
    and (ready_at is null or (ready_at >= requested_at and expires_at > ready_at))
  ),
  constraint tenant_export_contents_check check (
    (size_bytes is null or size_bytes > 0) and (sha256 is null or length(sha256) = 32)
    and (files is null or files > 0) and (rows is null or rows >= 0)
  ),
  constraint tenant_export_failed check ((status = 'failed') = (failed_at is not null)),
  constraint tenant_export_expired check ((status = 'expired') = (expired_at is not null))
);
select platform.enable_tenant_isolation('saas.tenant_export');

create unique index tenant_export_one_preparing on saas.tenant_export (tenant_id) where status = 'preparing';
create index tenant_export_requested_idx on saas.tenant_export (tenant_id, requested_at desc);

-- What was asked stays: only the outcome changes, from preparing to ready or failed, and from ready to expired.
create function saas.tenant_export_moves_forward() returns trigger
  language plpgsql
  as $$
begin
  if (new.id, new.tenant_id, new.requested_at, new.requested_by)
      is distinct from (old.id, old.tenant_id, old.requested_at, old.requested_by)
    or old.status in ('failed', 'expired') and new is distinct from old
    or old.status = 'ready' and (new.status not in ('ready', 'expired')
      or (new.ready_at, new.expires_at, new.file_name, new.size_bytes, new.sha256, new.files, new.rows)
        is distinct from (old.ready_at, old.expires_at, old.file_name, old.size_bytes, old.sha256, old.files, old.rows)) then
    raise exception 'tenant export % keeps what was recorded', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger tenant_export_moves_forward
  before update on saas.tenant_export
  for each row execute function saas.tenant_export_moves_forward();
