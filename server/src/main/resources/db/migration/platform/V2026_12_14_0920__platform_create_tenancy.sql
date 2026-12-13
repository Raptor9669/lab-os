-- Tenants, sites, users and role grants (implementation guide §22.3; plan §6.1 principle 7).
--
-- A tenant is one legal entity: the data fiduciary for its patients. Sites belong to a tenant.
-- Even a Solo lab has a tenant and a site, so growing into a chain is configuration, not a
-- migration (plan §6.1 principle 12).

-- The tenant registry is global: it maps a Keycloak organization to a tenant before any tenant
-- is set, and holds no patient data (guide §6.3).
create table platform.tenant (
  id           uuid primary key,
  slug         text not null,
  legal_name   text not null,
  display_name text not null,
  status       text not null,
  created_at   timestamptz not null,
  updated_at   timestamptz not null,
  version      integer not null,
  constraint tenant_slug_key unique (slug),
  constraint tenant_slug_format check (slug ~ '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$'),
  constraint tenant_status_check check (status in ('active', 'suspended', 'exited'))
);

create table platform.site (
  id          uuid primary key,
  tenant_id   uuid not null references platform.tenant (id),
  code        text not null,
  name        text not null,
  state_code  text not null,
  pincode     text not null,
  status      text not null,
  created_at  timestamptz not null,
  created_by  uuid,
  updated_at  timestamptz not null,
  updated_by  uuid,
  version     integer not null,
  -- Lets other tables reference (tenant_id, site_id), so a row can never point at another
  -- tenant's site.
  constraint site_tenant_id_key unique (tenant_id, id),
  constraint site_code_key unique (tenant_id, code),
  -- The code starts visit and bill numbers, which must fit in 16 characters (guide §6.4).
  constraint site_code_format check (code ~ '^[A-Z][A-Z0-9]{1,5}$'),
  -- ISO 3166-2:IN. Behaviour that varies by state comes from rule-packs, never from code.
  constraint site_state_code_format check (state_code ~ '^IN-[A-Z]{2}$'),
  constraint site_pincode_format check (pincode ~ '^[1-9][0-9]{5}$'),
  constraint site_status_check check (status in ('active', 'closed'))
);
select platform.enable_tenant_isolation('platform.site');

-- A staff member's account in one tenant. The person signs in through Keycloak; `subject` is
-- their Keycloak user ID. Permissions aren't in tokens: they come from role grants (guide §8.1).
create table platform.app_user (
  id           uuid primary key,
  tenant_id    uuid not null references platform.tenant (id),
  subject      text not null,
  display_name text not null,
  email        text,
  status       text not null,
  created_at   timestamptz not null,
  created_by   uuid,
  updated_at   timestamptz not null,
  updated_by   uuid,
  version      integer not null,
  constraint app_user_tenant_id_key unique (tenant_id, id),
  constraint app_user_subject_key unique (tenant_id, subject),
  constraint app_user_status_check check (status in ('active', 'deactivated'))
);
select platform.enable_tenant_isolation('platform.app_user');

-- A standard role (front desk, technologist, signatory ...) granted to a user, for one site or,
-- when site_id is NULL, for every site of the tenant. Revoking keeps the row for the audit trail.
create table platform.role_grant (
  id         uuid primary key,
  tenant_id  uuid not null references platform.tenant (id),
  user_id    uuid not null,
  role       text not null,
  site_id    uuid,
  granted_at timestamptz not null,
  granted_by uuid,
  revoked_at timestamptz,
  revoked_by uuid,
  constraint role_grant_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint role_grant_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint role_grant_role_format check (role ~ '^[a-z][a-z-]*$'),
  constraint role_grant_revocation check (revoked_by is null or revoked_at is not null)
);
select platform.enable_tenant_isolation('platform.role_grant');

create unique index role_grant_active_key
  on platform.role_grant (tenant_id, user_id, role, site_id) nulls not distinct
  where revoked_at is null;
create index role_grant_user_idx on platform.role_grant (tenant_id, user_id) where revoked_at is null;
