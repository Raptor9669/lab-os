-- The India base catalogue, shared by every lab: imported from catalog/base/ at start-up, and
-- never changed once published (REQ-CATL-001).

create table catalog.base_test (
  code            text primary key,
  release         text not null,
  name            text not null,
  loinc_code      text not null,
  ucum_unit       text,
  specimen_code   text not null,
  specimen_name   text not null,
  methods         text[] not null,
  synonyms        text[] not null,
  source          text not null,
  approved_by     text not null,
  approved_on     date not null,
  content_hash    text not null,
  imported_at     timestamptz not null,
  constraint base_test_code_format check (code ~ '^[A-Z][A-Z0-9-]{0,31}$'),
  constraint base_test_release_format check (release ~ '^[0-9]{4}\.[0-9]{2}\.[0-9]+$'),
  constraint base_test_loinc_format check (loinc_code ~ '^[0-9]{1,7}-[0-9]$'),
  constraint base_test_specimen_format check (specimen_code ~ '^[0-9]{6,18}$'),
  constraint base_test_content_hash_format check (content_hash ~ '^[0-9a-f]{64}$')
);

revoke update on catalog.base_test from labos_app;
