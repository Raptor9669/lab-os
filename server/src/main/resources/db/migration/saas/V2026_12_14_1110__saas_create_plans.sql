-- Plans (plan §5.2, §5.3): the same in every cell, so global tables (guide §6.3).
--
-- The server imports them at start-up from server/src/main/resources/saas/plans.yaml, the
-- versioned package every cell takes (plan §6.7). A published version never changes: the server
-- may add versions but not update them, and refuses to start when the file's copy of a version
-- differs from the one it imported (content_hash).

create table saas.plan (
  code        text primary key,
  imported_at timestamptz not null,
  constraint plan_code_format check (code ~ '^[a-z][a-z0-9-]*$')
);

create table saas.plan_version (
  plan_code    text not null references saas.plan (code),
  version      integer not null,
  -- A move to a higher tier is an upgrade, which starts at once; any other starts at renewal.
  tier         integer not null,
  published_on date not null,
  features     text[] not null,
  -- Every limit the version sets: a number, or null for none.
  limits       jsonb not null,
  content_hash text not null,
  imported_at  timestamptz not null,
  primary key (plan_code, version),
  constraint plan_version_version_positive check (version > 0),
  constraint plan_version_tier_positive check (tier > 0),
  constraint plan_version_limits_object check (jsonb_typeof(limits) = 'object'),
  constraint plan_version_content_hash_format check (content_hash ~ '^[0-9a-f]{64}$')
);

revoke update on saas.plan, saas.plan_version from labos_app;
