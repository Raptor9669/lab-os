-- Visits' discounts (REQ-BILL-008, REQ-BILL-009, ADR-053, guide §22.12).
--
-- The desk asks for a discount on a visit before billing it. Within the requester's limit it is
-- approved at once; above it, it waits until someone else whose limit covers it approves or refuses
-- it. The visit is orders' row, held by ID.

create table billing.discount (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  visit_id       uuid not null,
  visit_number   text not null,
  site_id        uuid not null,
  -- The visit's total when the discount was asked for.
  subtotal_paise bigint not null,
  -- The percent asked for, or null when an amount was; the amount is what the bill takes off.
  percent        smallint,
  amount_paise   bigint not null,
  reason         text not null,
  status         text not null,
  requested_at   timestamptz not null,
  requested_by   uuid not null,
  -- Who approved, refused or withdrew it, and when; the requester when it was within their limit.
  decided_at     timestamptz,
  decided_by     uuid,
  -- Why it was refused.
  note           text,
  version        integer not null,
  constraint discount_tenant_id_key unique (tenant_id, id),
  constraint discount_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint discount_requester_fk foreign key (tenant_id, requested_by) references platform.app_user (tenant_id, id),
  constraint discount_decider_fk foreign key (tenant_id, decided_by) references platform.app_user (tenant_id, id),
  constraint discount_status_known check (status in ('pending', 'approved', 'refused', 'withdrawn')),
  constraint discount_percent_range check (percent between 1 and 100),
  constraint discount_amount_range check (amount_paise between 1 and subtotal_paise),
  constraint discount_reason_length check (char_length(reason) between 1 and 200),
  constraint discount_note_length check (char_length(note) between 1 and 200),
  constraint discount_decided check ((status = 'pending') = (decided_at is null) and (decided_at is null) = (decided_by is null)),
  constraint discount_note_when_refused check ((status = 'refused') = (note is not null)),
  constraint discount_version_check check (version > 0)
);

select platform.enable_tenant_isolation('billing.discount');
grant update (status, decided_at, decided_by, note, version) on billing.discount to labos_app;

-- One discount waiting or approved per visit; to change it, the desk withdraws it and asks again.
create unique index discount_live_idx on billing.discount (tenant_id, visit_id) where status in ('pending', 'approved');
create index discount_pending_idx on billing.discount (tenant_id, requested_at) where status = 'pending';
create index discount_visit_idx on billing.discount (tenant_id, visit_id, requested_at);

-- A bill copies its visit's approved discount; its total is the subtotal less the discount.
alter table billing.bill
  add column subtotal_paise bigint,
  add column discount_id uuid,
  add column discount_paise bigint,
  add column discount_reason text;

update billing.bill set subtotal_paise = total_paise;

alter table billing.bill
  alter column subtotal_paise set not null,
  add constraint bill_discount_fk foreign key (tenant_id, discount_id) references billing.discount (tenant_id, id),
  add constraint bill_discount_key unique (tenant_id, discount_id),
  add constraint bill_discount_whole check (
    (discount_id is null) = (discount_paise is null) and (discount_id is null) = (discount_reason is null)
  ),
  add constraint bill_discount_total check (total_paise = subtotal_paise - coalesce(discount_paise, 0)),
  add constraint bill_discount_range check (discount_paise between 1 and subtotal_paise);
