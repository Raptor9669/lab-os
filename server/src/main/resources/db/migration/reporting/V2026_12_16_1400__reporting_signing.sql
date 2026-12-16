-- Reporting: signatories' certificates, signing in batches, and the signed versions of reports
-- (implementation guide §10.4, §10.6, §22.17, ADR-048).

-- A report is authorised once a signatory has signed its first version.
alter table reporting.report
  drop constraint report_status_check,
  drop constraint report_ready_check,
  add column authorised_at timestamptz,
  add constraint report_status_check check (status in ('draft', 'ready', 'authorised')),
  add constraint report_ready_check check (
    (status <> 'draft') = (validated = tests)
    and (status <> 'draft') = (ready_at is not null)
    and (status = 'authorised') = (authorised_at is not null)
  );

grant update (authorised_at) on reporting.report to labos_app;

-- The certificate each signatory signs with, from their DSC token, checked when it is registered:
-- it chains to a trusted root, is Class 3, isn't revoked, and is in their registered name. One is in
-- use at a time; a new one replaces it, and the old one stays, since signed versions name it.
create table reporting.signing_certificate (
  id            uuid primary key,
  tenant_id     uuid not null references platform.tenant (id),
  user_id       uuid not null,
  -- The path from the signatory's certificate up to, not including, the trusted root, as a PkiPath.
  chain         bytea not null,
  -- SHA-256 of the signatory's certificate, in hex, as the helper and the staff web show it.
  fingerprint   text not null,
  subject_name  text not null,
  issuer_name   text not null,
  serial_number text not null,
  not_before    timestamptz not null,
  not_after     timestamptz not null,
  status        text not null,
  registered_at timestamptz not null,
  replaced_at   timestamptz,
  constraint signing_certificate_tenant_id_key unique (tenant_id, id),
  constraint signing_certificate_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint signing_certificate_status_check check (status in ('active', 'replaced')),
  constraint signing_certificate_replaced_check check ((status = 'replaced') = (replaced_at is not null)),
  constraint signing_certificate_fingerprint_check check (fingerprint ~ '^[0-9a-f]{64}$'),
  constraint signing_certificate_dates_check check (not_before < not_after)
);

select platform.enable_tenant_isolation('reporting.signing_certificate');
grant update (status, replaced_at) on reporting.signing_certificate to labos_app;

create unique index signing_certificate_active_idx on reporting.signing_certificate (tenant_id, user_id) where status = 'active';

-- Reports a signatory chose to sign together, waiting for their token's signatures. Each report's
-- PDF is rendered when the batch is made, with the signing time fixed, and kept here only until the
-- batch completes or lapses: then it is cleared, since the signed version is the record.
create table reporting.sign_batch (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  signatory_id   uuid not null,
  certificate_id uuid not null,
  status         text not null,
  signing_time   timestamptz not null,
  expires_at     timestamptz not null,
  -- SHA-256 over every report's data to sign, in order: what the helper shows, shortened.
  checksum       bytea not null,
  created_at     timestamptz not null,
  closed_at      timestamptz,
  version        integer not null,
  constraint sign_batch_tenant_id_key unique (tenant_id, id),
  constraint sign_batch_signatory_fk foreign key (tenant_id, signatory_id) references platform.app_user (tenant_id, id),
  constraint sign_batch_certificate_fk foreign key (tenant_id, certificate_id)
    references reporting.signing_certificate (tenant_id, id),
  constraint sign_batch_status_check check (status in ('open', 'completed', 'lapsed')),
  constraint sign_batch_closed_check check ((status = 'open') = (closed_at is null)),
  constraint sign_batch_checksum_check check (octet_length(checksum) = 32),
  constraint sign_batch_version_check check (version > 0)
);

select platform.enable_tenant_isolation('reporting.sign_batch');
grant update (status, closed_at, version) on reporting.sign_batch to labos_app;

create index sign_batch_open_idx on reporting.sign_batch (tenant_id, expires_at) where status = 'open';

create table reporting.sign_batch_item (
  tenant_id      uuid not null references platform.tenant (id),
  batch_id       uuid not null,
  position       integer not null,
  report_id      uuid not null,
  -- The report's row version when the batch was made: signing stops if it has moved since.
  report_version integer not null,
  -- The version the signature makes, its ID fixed because the PDF's QR code carries it.
  version_id     uuid not null,
  content_hash   bytea not null,
  document       bytea,
  to_be_signed   bytea not null,
  constraint sign_batch_item_pkey primary key (tenant_id, batch_id, position),
  constraint sign_batch_item_report_key unique (tenant_id, batch_id, report_id),
  constraint sign_batch_item_version_key unique (tenant_id, version_id),
  constraint sign_batch_item_batch_fk foreign key (tenant_id, batch_id) references reporting.sign_batch (tenant_id, id),
  constraint sign_batch_item_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id),
  constraint sign_batch_item_hash_check check (octet_length(content_hash) = 32)
);

select platform.enable_tenant_isolation('reporting.sign_batch_item');
grant update (document) on reporting.sign_batch_item to labos_app;

-- Each signed version of a report: its PDF in write-once storage and its hash, what rendered it, who
-- signed it with which certificate and when, and the little the verification page shows (guide
-- §10.6): the lab, the patient's initials, age and sex, the tests and the signatory. A version is
-- never changed but to be superseded by an amendment.
create table reporting.report_version (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  report_id          uuid not null,
  number             integer not null,
  status             text not null,
  content_hash       bytea not null,
  template_id        text not null,
  template_version   integer not null,
  -- The lab's template configuration's hash, once labs configure templates (guide §10.2).
  configuration_hash bytea,
  file_key           text not null,
  sha256             bytea not null,
  size_bytes         integer not null,
  signed_by          uuid not null,
  certificate_id     uuid not null,
  signed_at          timestamptz not null,
  retain_until       timestamptz not null,
  lab_name           text not null,
  site_name          text not null,
  patient_initials   text not null,
  patient_age        text not null,
  patient_sex        text not null,
  test_names         text[] not null,
  signatory_name     text not null,
  created_at         timestamptz not null,
  constraint report_version_tenant_id_key unique (tenant_id, id),
  constraint report_version_number_key unique (tenant_id, report_id, number),
  constraint report_version_file_key unique (file_key),
  constraint report_version_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id),
  constraint report_version_signer_fk foreign key (tenant_id, signed_by) references platform.app_user (tenant_id, id),
  constraint report_version_certificate_fk foreign key (tenant_id, certificate_id)
    references reporting.signing_certificate (tenant_id, id),
  constraint report_version_status_check check (status in ('authorised', 'superseded')),
  constraint report_version_number_check check (number > 0),
  constraint report_version_hash_check check (octet_length(content_hash) = 32 and octet_length(sha256) = 32),
  constraint report_version_size_check check (size_bytes > 0),
  constraint report_version_retention_check check (retain_until > signed_at),
  constraint report_version_tests_check check (cardinality(test_names) > 0)
);

select platform.enable_tenant_isolation('reporting.report_version');

create index report_version_report_idx on reporting.report_version (tenant_id, report_id, number);
