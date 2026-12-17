-- Day-end closes (REQ-BILL-013, ADR-056, guide §22.12): each staff member closes their own day at a
-- site once, against what the records expect, with a reason for any difference. A close keeps every
-- figure as it was and never changes.

create table billing.day_close (
  id                  uuid primary key,
  tenant_id           uuid not null references platform.tenant (id),
  site_id             uuid not null,
  user_id             uuid not null,
  -- The day in IST.
  business_date       date not null,
  cash_in_paise       bigint not null,
  cash_out_paise      bigint not null,
  upi_in_paise        bigint not null,
  upi_out_paise       bigint not null,
  counted_cash_paise  bigint not null,
  counted_upi_paise   bigint not null,
  -- The bills they issued that day, their total, the discounts on them and what was still due on them.
  bills_count         integer not null,
  billed_paise        bigint not null,
  discounts_paise     bigint not null,
  dues_paise          bigint not null,
  -- What payments from advances took, which moves no money.
  from_advances_paise bigint not null,
  refunds_count       integer not null,
  -- Why what was counted differs from what was expected; null when it doesn't.
  reason              text,
  closed_at           timestamptz not null,
  constraint day_close_tenant_id_key unique (tenant_id, id),
  constraint day_close_once unique (tenant_id, site_id, user_id, business_date),
  constraint day_close_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint day_close_user_fk foreign key (tenant_id, user_id) references platform.app_user (tenant_id, id),
  constraint day_close_amounts check (
    cash_in_paise >= 0 and cash_out_paise >= 0 and upi_in_paise >= 0 and upi_out_paise >= 0
    and counted_cash_paise between 0 and 10000000000 and counted_upi_paise between 0 and 10000000000
    and bills_count >= 0 and billed_paise >= 0 and discounts_paise >= 0 and dues_paise >= 0
    and from_advances_paise >= 0 and refunds_count >= 0
  ),
  constraint day_close_reason_length check (char_length(reason) between 1 and 200),
  constraint day_close_reason_when_different check (
    (reason is not null) = (
      counted_cash_paise <> cash_in_paise - cash_out_paise or counted_upi_paise <> upi_in_paise - upi_out_paise
    )
  ),
  constraint day_close_not_ahead check (business_date <= (closed_at at time zone 'Asia/Kolkata')::date)
);

select platform.enable_tenant_isolation('billing.day_close');

create index day_close_site_date_idx on billing.day_close (tenant_id, site_id, business_date);

-- What each person took and issued at a site in a day is found by who and when.
create index payment_received_by_idx on billing.payment (tenant_id, received_by, received_at);
create index advance_received_by_idx on billing.advance (tenant_id, received_by, received_at);
create index bill_issued_by_idx on billing.bill (tenant_id, issued_by, issued_at);
create index refund_requested_by_idx on billing.refund (tenant_id, requested_by, decided_at) where status = 'issued';
