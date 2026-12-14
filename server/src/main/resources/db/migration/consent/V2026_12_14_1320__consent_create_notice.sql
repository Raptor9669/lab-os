-- Each lab's notices, and every version it publishes (REQ-CONS-002). A version is a template's
-- text with the lab's details filled in, kept exactly as patients are shown it: it is never
-- changed, and its content hash must match its content. Consents will cite the version.

create table consent.notice (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  template   text not null,
  -- How many versions are published, so the latest one's number. It is the notice's ETag.
  version    integer not null,
  created_at timestamptz not null,
  created_by uuid,
  updated_at timestamptz not null,
  updated_by uuid,
  constraint notice_tenant_id_key unique (tenant_id, id),
  constraint notice_template_key unique (tenant_id, template),
  constraint notice_version_positive check (version > 0)
);

select platform.enable_tenant_isolation('consent.notice');

create table consent.notice_version (
  id                uuid primary key,
  tenant_id         uuid not null references platform.tenant (id),
  notice_id         uuid not null,
  number            integer not null,
  template          text not null,
  template_version  integer not null,
  fiduciary_name    text not null,
  fiduciary_address text not null,
  contact_email     text not null,
  contact_phone     text not null,
  languages         text[] not null,
  -- The notice in each language as JSON, exactly as shown, and its SHA-256.
  content           text not null,
  content_hash      text not null,
  -- Kept as long as the consents given on it; the retention engine sets the date (plan §4.7).
  retention_class   text not null,
  retain_until      date,
  published_at      timestamptz not null,
  published_by      uuid not null,
  constraint notice_version_tenant_id_key unique (tenant_id, id),
  constraint notice_version_number_key unique (tenant_id, notice_id, number),
  constraint notice_version_notice_fk foreign key (tenant_id, notice_id) references consent.notice (tenant_id, id),
  constraint notice_version_template_fk foreign key (template, template_version)
    references consent.notice_template (template, version),
  constraint notice_version_number_positive check (number > 0),
  constraint notice_version_fiduciary_name_length check (char_length(fiduciary_name) between 1 and 200),
  constraint notice_version_fiduciary_address_length check (char_length(fiduciary_address) between 1 and 500),
  constraint notice_version_contact_email_length check (char_length(contact_email) between 3 and 254),
  constraint notice_version_contact_phone_length check (char_length(contact_phone) between 6 and 20),
  constraint notice_version_languages_present check (cardinality(languages) > 0),
  constraint notice_version_content_json check (content is json array),
  constraint notice_version_content_hash check (content_hash = encode(sha256(convert_to(content, 'UTF8')), 'hex'))
);

select platform.enable_tenant_isolation('consent.notice_version');

revoke update on consent.notice_version from labos_app;
