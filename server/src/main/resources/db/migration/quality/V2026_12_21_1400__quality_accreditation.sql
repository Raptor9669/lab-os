-- NABL symbol control (REQ-QUAL-007, REQ-QUAL-008, ADR-084): a site's accreditation and the tests
-- in its scope. Tests are catalog's, so they have no foreign key here.

-- A site's NABL accreditation: its certificate number, the days it is valid, the symbol NABL issued
-- to the lab, in write-once storage, and its suspension. At most one a site; renewing it changes it.
create table quality.accreditation (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  site_id            uuid not null,
  certificate_number text not null,
  valid_from         date not null,
  valid_until        date not null,
  symbol_file        text,
  symbol_sha256      bytea,
  suspended_at       timestamptz,
  suspended_by       uuid,
  suspension_reason  text,
  created_at         timestamptz not null,
  created_by         uuid not null,
  updated_at         timestamptz not null,
  updated_by         uuid not null,
  version            integer not null,
  constraint accreditation_tenant_id_key unique (tenant_id, id),
  constraint accreditation_site_key unique (tenant_id, site_id),
  constraint accreditation_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint accreditation_certificate_check check (certificate_number ~ '^[A-Za-z0-9][A-Za-z0-9/-]{0,29}$'),
  constraint accreditation_dates_check check (valid_until >= valid_from),
  constraint accreditation_symbol check ((symbol_file is null) = (symbol_sha256 is null)),
  constraint accreditation_symbol_sha256_check check (symbol_sha256 is null or length(symbol_sha256) = 32),
  constraint accreditation_suspended check (
    (suspended_at is null and suspended_by is null and suspension_reason is null)
    or (suspended_at is not null and suspended_by is not null and length(suspension_reason) between 1 and 500)
  ),
  constraint accreditation_version_check check (version > 0)
);

select platform.enable_tenant_isolation('quality.accreditation');
grant update (
  certificate_number, valid_from, valid_until, symbol_file, symbol_sha256, suspended_at, suspended_by,
  suspension_reason, updated_at, updated_by, version
) on quality.accreditation to labos_app;

-- A test in an accreditation's scope, from when it was added until it was removed. Adding it again
-- is a row of its own, so the history stays.
create table quality.accreditation_scope (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  accreditation_id uuid not null,
  test_id          uuid not null,
  added_at         timestamptz not null,
  added_by         uuid not null,
  removed_at       timestamptz,
  removed_by       uuid,
  constraint accreditation_scope_accreditation_fk
    foreign key (tenant_id, accreditation_id) references quality.accreditation (tenant_id, id),
  constraint accreditation_scope_removed check ((removed_at is null) = (removed_by is null)),
  constraint accreditation_scope_removed_after check (removed_at is null or removed_at >= added_at)
);

create unique index accreditation_scope_current_idx
  on quality.accreditation_scope (tenant_id, accreditation_id, test_id) where removed_at is null;
create index accreditation_scope_history_idx on quality.accreditation_scope (tenant_id, accreditation_id, added_at);

select platform.enable_tenant_isolation('quality.accreditation_scope');
grant update (removed_at, removed_by) on quality.accreditation_scope to labos_app;
