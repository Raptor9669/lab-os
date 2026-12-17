-- Each billing role's discount limit (REQ-PRIC-007, ADR-053, guide §22.10): the most a holder of
-- the role may discount a visit on their own, as a percent of the visit's total. A role with no row
-- has the default: 100 for the lab admin and 0 for the desk and accounts. The lab admin sets a
-- limit, and the last one set stands.

create table pricing.discount_rule (
  tenant_id     uuid not null references platform.tenant (id),
  role          text not null,
  limit_percent smallint not null,
  set_at        timestamptz not null,
  set_by        uuid not null,
  constraint discount_rule_pkey primary key (tenant_id, role),
  constraint discount_rule_setter_fk foreign key (tenant_id, set_by) references platform.app_user (tenant_id, id),
  constraint discount_rule_role_known check (role in ('front_desk', 'accounts', 'lab_admin')),
  constraint discount_rule_limit check (limit_percent between 0 and 100)
);

select platform.enable_tenant_isolation('pricing.discount_rule');
grant update (limit_percent, set_at, set_by) on pricing.discount_rule to labos_app;
