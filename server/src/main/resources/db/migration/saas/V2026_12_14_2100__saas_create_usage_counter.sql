-- What each lab uses a month against its plan's limits, such as patient visits (guide §22.4,
-- plan §5.2). Modules count through UsageMeter, in the transaction of what they count, so the
-- count is exact. Going over a monthly limit is billed, never refused.

create table saas.usage_counter (
  tenant_id uuid not null references platform.tenant (id),
  -- The declared limit counted against, such as orders.monthly-visits.
  meter     text not null,
  -- The first day of the month in IST.
  month     date not null,
  quantity  bigint not null,
  constraint usage_counter_pkey primary key (tenant_id, meter, month),
  constraint usage_counter_month_start check (extract(day from month) = 1),
  constraint usage_counter_positive check (quantity > 0)
);

select platform.enable_tenant_isolation('saas.usage_counter');
