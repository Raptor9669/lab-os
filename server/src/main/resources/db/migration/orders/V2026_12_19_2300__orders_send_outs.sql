-- Send-outs to reference labs (ADR-066): the labs the lab sends tests to, and each test sent, with
-- the reference lab's report once it comes back.

-- A send-out names its test within the tenant.
alter table orders.order_item add constraint order_item_tenant_id_key unique (tenant_id, id);

create table orders.reference_lab (
  id            uuid primary key,
  tenant_id     uuid not null references platform.tenant (id),
  name          text not null,
  city          text,
  -- Its NABL certificate number.
  accreditation text,
  created_at    timestamptz not null,
  created_by    uuid,
  retired_at    timestamptz,
  retired_by    uuid,
  constraint reference_lab_tenant_id_key unique (tenant_id, id),
  constraint reference_lab_name_size check (char_length(name) between 1 and 80 and name = btrim(name)),
  constraint reference_lab_city_size check (char_length(city) between 1 and 60),
  constraint reference_lab_accreditation_size check (char_length(accreditation) between 1 and 40),
  constraint reference_lab_retired check (retired_by is null or retired_at is not null)
);
select platform.enable_tenant_isolation('orders.reference_lab');
grant update (retired_at, retired_by) on orders.reference_lab to labos_app;

-- A name once among the reference labs in use; a retired lab's may be used again.
create unique index reference_lab_name_in_use on orders.reference_lab (tenant_id, lower(name)) where retired_at is null;

create table orders.send_out (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  -- The test sent, once.
  order_item_id    uuid not null,
  visit_id         uuid not null,
  site_id          uuid not null,
  reference_lab_id uuid not null,
  note             text,
  dispatched_at    timestamptz not null,
  dispatched_by    uuid,
  -- The reference lab's report, once it came back: where it is kept, <tenant>/send-out-reports/<name>.
  received_at      timestamptz,
  received_by      uuid,
  reference        text,
  file_key         text,
  content_type     text,
  size_bytes       integer,
  sha256           bytea,
  constraint send_out_tenant_id_key unique (tenant_id, id),
  constraint send_out_item_once unique (tenant_id, order_item_id),
  constraint send_out_item_fk foreign key (tenant_id, order_item_id) references orders.order_item (tenant_id, id),
  constraint send_out_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint send_out_reference_lab_fk foreign key (tenant_id, reference_lab_id) references orders.reference_lab (tenant_id, id),
  constraint send_out_file_key_unique unique (file_key),
  constraint send_out_note_size check (char_length(note) between 1 and 200),
  constraint send_out_reference_size check (char_length(reference) between 1 and 40),
  constraint send_out_content_type_known check (content_type in ('image/jpeg', 'image/png', 'application/pdf')),
  constraint send_out_size_bounded check (size_bytes between 1 and 10485760),
  constraint send_out_sha256_length check (octet_length(sha256) = 32),
  -- The report and its details come together, and after the dispatch.
  constraint send_out_received check (
    (received_at is null) = (file_key is null)
    and (file_key is null) = (content_type is null)
    and (file_key is null) = (size_bytes is null)
    and (file_key is null) = (sha256 is null)
    and (received_at is not null or reference is null)
    and received_at >= dispatched_at
  )
);
select platform.enable_tenant_isolation('orders.send_out');
grant update (received_at, received_by, reference, file_key, content_type, size_bytes, sha256) on orders.send_out to labos_app;

create index send_out_open_idx on orders.send_out (tenant_id, site_id, dispatched_at) where received_at is null;
create index send_out_received_idx on orders.send_out (tenant_id, site_id, received_at) where received_at is not null;
create index send_out_visit_idx on orders.send_out (tenant_id, visit_id);

-- A report once received is kept as it came (REQ-PLAT-025).
create function orders.send_out_received_once() returns trigger
  language plpgsql
  as $$
begin
  if old.received_at is not null and (new.received_at, new.received_by, new.reference, new.file_key, new.content_type,
      new.size_bytes, new.sha256) is distinct from (old.received_at, old.received_by, old.reference, old.file_key,
      old.content_type, old.size_bytes, old.sha256) then
    raise exception 'send-out % keeps the report received for it', old.id using errcode = 'check_violation';
  end if;
  return new;
end;
$$;

create trigger send_out_received_once
  before update on orders.send_out
  for each row execute function orders.send_out_received_once();
