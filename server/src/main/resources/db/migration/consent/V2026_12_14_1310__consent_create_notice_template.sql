-- Notice templates, shared by every lab: notice texts as counsel approved them, in each language
-- they come in, with placeholders for a lab's own details. Imported from consent/notices/ at
-- start-up, and never changed once published (REQ-CONS-001).

create table consent.notice_template (
  template           text not null,
  version            integer not null,
  approved_by        text not null,
  approved_on        date not null,
  approval_reference text not null,
  -- The purposes a patient consents to, by code, in the order the notice lists them.
  purposes           text[] not null,
  -- The notice in each language, in the order they are offered.
  texts              jsonb not null,
  imported_at        timestamptz not null,
  constraint notice_template_pkey primary key (template, version),
  constraint notice_template_template_format check (template ~ '^[a-z][a-z0-9-]{0,31}$'),
  constraint notice_template_version_positive check (version > 0),
  constraint notice_template_purposes_present check (cardinality(purposes) > 0),
  constraint notice_template_texts_present check (jsonb_typeof(texts) = 'array' and jsonb_array_length(texts) > 0)
);

revoke update on consent.notice_template from labos_app;
