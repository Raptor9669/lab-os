-- Refunds and cancellations (REQ-BILL-012, ADR-055, guide §22.12): money given back for a bill or an
-- advance, with a reason, asked for by a biller and issued by someone who approves refunds. A refund
-- that cancels its bill gives back everything paid on it. An issued refund with money in it is
-- numbered per site and financial year: the site's bill prefix, the year and R with five digits.

-- The last refund receipt number given at each site in each financial year; the issuing transaction
-- locks its site's row for the year, so numbers have no gaps.
create table billing.refund_series (
  tenant_id      uuid not null,
  site_id        uuid not null,
  financial_year smallint not null,
  last_value     integer not null,
  constraint refund_series_pkey primary key (tenant_id, site_id, financial_year),
  constraint refund_series_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint refund_series_year check (financial_year between 2000 and 2099),
  constraint refund_series_positive check (last_value > 0)
);

select platform.enable_tenant_isolation('billing.refund_series');
grant update on billing.refund_series to labos_app;

create table billing.refund (
  id             uuid primary key,
  tenant_id      uuid not null references platform.tenant (id),
  -- The site of its bill or advance, where it is issued and numbered.
  site_id        uuid not null,
  patient_id     uuid not null,
  bill_id        uuid,
  advance_id     uuid,
  cancels_bill   boolean not null,
  -- How the lab pays it back; null for a cancellation with nothing to give back.
  method         text,
  amount_paise   bigint not null,
  reason         text not null,
  status         text not null,
  requested_at   timestamptz not null,
  requested_by   uuid not null,
  -- Who issued, refused or withdrew it, and when; the requester when they approve refunds.
  decided_at     timestamptz,
  decided_by     uuid,
  -- Why it was refused.
  note           text,
  -- Its receipt, once issued with money in it.
  number         text,
  financial_year smallint,
  version        integer not null,
  constraint refund_tenant_id_key unique (tenant_id, id),
  constraint refund_number_key unique (tenant_id, number),
  constraint refund_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint refund_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint refund_advance_fk foreign key (tenant_id, advance_id) references billing.advance (tenant_id, id),
  constraint refund_requester_fk foreign key (tenant_id, requested_by) references platform.app_user (tenant_id, id),
  constraint refund_decider_fk foreign key (tenant_id, decided_by) references platform.app_user (tenant_id, id),
  constraint refund_of_one check ((bill_id is null) <> (advance_id is null)),
  constraint refund_cancels_a_bill check (not cancels_bill or bill_id is not null),
  constraint refund_status_known check (status in ('pending', 'issued', 'refused', 'withdrawn')),
  constraint refund_method_known check (method in ('cash', 'upi')),
  constraint refund_amount check (amount_paise between 0 and 100000000 and (amount_paise > 0 or cancels_bill)),
  constraint refund_method_when_money check ((method is null) = (amount_paise = 0)),
  constraint refund_reason_length check (char_length(reason) between 1 and 200),
  constraint refund_note_length check (char_length(note) between 1 and 200),
  constraint refund_decided check ((status = 'pending') = (decided_at is null) and (decided_at is null) = (decided_by is null)),
  constraint refund_note_when_refused check ((status = 'refused') = (note is not null)),
  constraint refund_number_format check (number ~ '^[A-Z][A-Z0-9]{0,3}/[0-9]{4}/R[0-9]{5}$'),
  constraint refund_numbered check (
    (number is null) = (financial_year is null)
    and (number is not null) = (status = 'issued' and amount_paise > 0)
  ),
  constraint refund_version_check check (version > 0)
);

select platform.enable_tenant_isolation('billing.refund');
grant update (status, decided_at, decided_by, note, number, financial_year, version) on billing.refund to labos_app;

-- At most one refund waiting per bill and per advance, and one cancellation of a bill waiting or issued.
create unique index refund_bill_pending_idx on billing.refund (tenant_id, bill_id) where status = 'pending';
create unique index refund_advance_pending_idx on billing.refund (tenant_id, advance_id) where status = 'pending';
create unique index refund_cancellation_idx on billing.refund (tenant_id, bill_id)
  where cancels_bill and status in ('pending', 'issued');
create index refund_pending_idx on billing.refund (tenant_id, requested_at) where status = 'pending';
create index refund_bill_idx on billing.refund (tenant_id, bill_id, requested_at) where bill_id is not null;
create index refund_advance_idx on billing.refund (tenant_id, advance_id, requested_at) where advance_id is not null;
create index refund_issued_idx on billing.refund (tenant_id, site_id, decided_at) where status = 'issued';
