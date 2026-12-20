-- Reporting: a report whose tests span more than one signatory's subjects is signed by each in
-- turn (ADR-106, REQ-REPT-032). The first signatory names the colleagues who sign the departments
-- outside their own subjects; the one PDF carries every signatory's block and, once each has
-- signed, every signature. It is authorised when the last has signed.

-- A co-signing under way, or done. Its PDF as signed so far, and the model it was rendered from,
-- are kept only while it is open: the signed version is the record. One is open for a report at a
-- time, and it stands only while the report's row version is the one it names.
create table reporting.co_signing (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  report_id      uuid not null,
  -- The version the last signature makes, its ID fixed because the PDF's QR code carries it.
  version_id     uuid not null,
  -- The report's row version after the latest signature: the co-signing stops if it has moved since.
  report_version integer not null,
  content_hash   bytea not null,
  document       bytea,
  model          jsonb,
  status         text not null,
  started_at     timestamptz not null,
  closed_at      timestamptz,
  -- Why it was cancelled: 'changed' when the report moved on, or what the signatory who cancelled it wrote.
  reason         text,
  constraint co_signing_tenant_id_key unique (tenant_id, id),
  constraint co_signing_version_key unique (tenant_id, version_id),
  constraint co_signing_report_fk foreign key (tenant_id, report_id) references reporting.report (tenant_id, id),
  constraint co_signing_status_check check (status in ('open', 'completed', 'cancelled')),
  constraint co_signing_closed_check check ((status = 'open') = (closed_at is null)),
  constraint co_signing_document_check check ((status = 'open') = (document is not null)),
  constraint co_signing_reason_check check ((status = 'cancelled') = (reason is not null)),
  constraint co_signing_reason_length_check check (reason is null or char_length(reason) between 1 and 500),
  constraint co_signing_hash_check check (octet_length(content_hash) = 32),
  constraint co_signing_report_version_check check (report_version > 0)
);

select platform.enable_tenant_isolation('reporting.co_signing');
grant update (report_version, document, model, status, closed_at, reason) on reporting.co_signing to labos_app;

create unique index co_signing_open_idx on reporting.co_signing (tenant_id, report_id) where status = 'open';

-- Each signatory of a co-signing, the first first: the departments they sign for, as the PDF prints
-- them, and, once they have signed, with which certificate, when, through which helper and with
-- what evidence of presence (ADR-049).
create table reporting.co_signature (
  tenant_id         uuid not null references platform.tenant (id),
  co_signing_id     uuid not null,
  position          integer not null,
  signatory_id      uuid not null,
  -- The name the staff registry recorded for them when the PDF was rendered, which it prints.
  signatory_name    text not null,
  departments       jsonb not null,
  certificate_id    uuid,
  signed_at         timestamptz,
  helper_id         uuid,
  presence_rule     text,
  presence_agent_id uuid,
  presence_address  text,
  constraint co_signature_pkey primary key (tenant_id, co_signing_id, position),
  constraint co_signature_signatory_key unique (tenant_id, co_signing_id, signatory_id),
  constraint co_signature_co_signing_fk foreign key (tenant_id, co_signing_id) references reporting.co_signing (tenant_id, id),
  constraint co_signature_signatory_fk foreign key (tenant_id, signatory_id) references platform.app_user (tenant_id, id),
  constraint co_signature_certificate_fk foreign key (tenant_id, certificate_id)
    references reporting.signing_certificate (tenant_id, id),
  constraint co_signature_position_check check (position >= 0),
  constraint co_signature_departments_check check (jsonb_typeof(departments) = 'array' and jsonb_array_length(departments) > 0),
  constraint co_signature_signed_check check (
    (signed_at is null) = (certificate_id is null)
    and (signed_at is null) = (helper_id is null)
    and (signed_at is null) = (presence_rule is null)
  ),
  constraint co_signature_presence_check check ((presence_agent_id is null) = (presence_address is null))
);

select platform.enable_tenant_isolation('reporting.co_signature');
grant update (certificate_id, signed_at, helper_id, presence_rule, presence_agent_id, presence_address)
  on reporting.co_signature to labos_app;

-- The reports waiting for a signatory's co-signature.
create index co_signature_waiting_idx on reporting.co_signature (tenant_id, signatory_id) where signed_at is null;

-- A batch's item says who else signs its report, when the signatory starts a co-signing, or which
-- co-signing it continues. One that continues a co-signing signs for the version the first named.
alter table reporting.sign_batch_item
  add column shares jsonb,
  add column co_signing_id uuid,
  drop constraint sign_batch_item_version_key,
  add constraint sign_batch_item_co_signing_fk foreign key (tenant_id, co_signing_id)
    references reporting.co_signing (tenant_id, id),
  add constraint sign_batch_item_co_signing_check check (shares is null or co_signing_id is null);

create unique index sign_batch_item_version_key on reporting.sign_batch_item (tenant_id, version_id) where co_signing_id is null;

-- A co-signed version's verification summary names those who co-signed it, after its first signatory.
alter table reporting.report_version add column co_signatory_names text[] not null default '{}';
