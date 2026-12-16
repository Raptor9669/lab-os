-- Rule-packs, and what a site's documents print about it (implementation guide §5.7, ADR-045).

-- Each rule-pack version the server has imported, from rulepacks/. The
-- same in every cell, so a global table (guide §6.3). A published version never changes: the server
-- may add versions but not update them, and refuses to start when the file's copy of a version
-- differs from the one it imported (content_hash).
create table platform.rule_pack_version (
  pack         text not null,
  version      text not null,
  content_hash text not null,
  imported_at  timestamptz not null,
  primary key (pack, version),
  constraint rule_pack_version_pack_format check (pack ~ '^in-[a-z0-9]+(-[a-z0-9]+)*$'),
  constraint rule_pack_version_version_format check (version ~ '^[0-9]{4}\.[0-9]{1,3}$'),
  constraint rule_pack_version_content_hash_format check (content_hash ~ '^[0-9a-f]{64}$')
);

revoke update on platform.rule_pack_version from labos_app;

-- The site's postal address, as reports print it, and its registration number under the law its
-- state's rule-pack names, where the pack names one. Both are the lab's own details, not a patient's.
alter table platform.site
  add column address text,
  add column registration_number text,
  add constraint site_address_length check (address is null or char_length(address) between 1 and 300),
  add constraint site_registration_number_format check (
    registration_number is null or registration_number ~ '^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$'
  );
