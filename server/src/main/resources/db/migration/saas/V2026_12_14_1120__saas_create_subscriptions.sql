-- Each lab's subscription (guide §22.4): the plan version it is on, and from when. A change is a
-- new row. Upgrades start at once and downgrades at renewal (plan §5.2); a change still waiting
-- to start is cancelled, not deleted, when another replaces it.
create table saas.tenant_subscription (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  plan_code      text not null,
  plan_version   integer not null,
  effective_from timestamptz not null,
  -- The end of the paid term, when a downgrade starts.
  renews_on      date not null,
  cancelled_at   timestamptz,
  created_at     timestamptz not null,
  created_by     uuid,
  constraint tenant_subscription_plan_version_fkey
    foreign key (plan_code, plan_version) references saas.plan_version (plan_code, version),
  constraint tenant_subscription_cancelled_after_creation check (cancelled_at is null or cancelled_at >= created_at)
);
select platform.enable_tenant_isolation('saas.tenant_subscription');

create index tenant_subscription_current_idx
  on saas.tenant_subscription (tenant_id, effective_from desc) where cancelled_at is null;

-- What a contract or a paid add-on changes for one lab (guide §22.4; plan §5.3 "+"): a feature
-- included or left out, or a limit set, from a time and, optionally, until one. Where two apply
-- to the same entitlement, the one that started later wins.
create table saas.entitlement_override (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  entitlement     text not null,
  kind            text not null,
  included        boolean,
  -- For a limit: the new value, or null for none.
  limit_value     bigint,
  reason          text not null,
  effective_from  timestamptz not null,
  effective_until timestamptz,
  created_at      timestamptz not null,
  created_by      uuid,
  constraint entitlement_override_kind_known check (kind in ('feature', 'limit')),
  constraint entitlement_override_value_matches_kind check (
    (kind = 'feature' and included is not null and limit_value is null)
    or (kind = 'limit' and included is null)
  ),
  constraint entitlement_override_limit_not_negative check (limit_value >= 0),
  constraint entitlement_override_period check (effective_until is null or effective_until > effective_from),
  constraint entitlement_override_reason_given check (length(btrim(reason)) > 0)
);
select platform.enable_tenant_isolation('saas.entitlement_override');

create index entitlement_override_entitlement_idx
  on saas.entitlement_override (tenant_id, entitlement, effective_from desc);
