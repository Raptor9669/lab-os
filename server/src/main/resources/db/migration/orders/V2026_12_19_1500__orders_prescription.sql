-- A visit's prescriptions (ADR-058, REQ-ORDR-007): photos or PDFs of the doctor's slip, each kept in
-- write-once storage (ADR-048) and recorded here. Nothing deletes or replaces one.

create table orders.prescription (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  visit_id     uuid not null,
  -- Where the file is kept: <tenant>/prescriptions/<name>.
  file_key     text not null,
  content_type text not null,
  size_bytes   integer not null,
  sha256       bytea not null,
  attached_at  timestamptz not null,
  attached_by  uuid,
  constraint prescription_tenant_id_key unique (tenant_id, id),
  constraint prescription_visit_fk foreign key (tenant_id, visit_id) references orders.visit (tenant_id, id),
  constraint prescription_same_bytes_once unique (tenant_id, visit_id, sha256),
  constraint prescription_file_key_unique unique (file_key),
  constraint prescription_content_type_known check (content_type in ('image/jpeg', 'image/png', 'application/pdf')),
  constraint prescription_size_bounded check (size_bytes between 1 and 10485760),
  constraint prescription_sha256_length check (octet_length(sha256) = 32)
);
select platform.enable_tenant_isolation('orders.prescription');

create index prescription_visit_idx on orders.prescription (tenant_id, visit_id, attached_at);
