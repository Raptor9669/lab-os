-- A UPI QR the desk shows for a bill, paid through the lab's own gateway (REQ-BILL-015, ADR-062).
-- A bill has at most one waiting: making another cancels it. Once the gateway confirms it was
-- paid, it names the payment recorded, or is unmatched when the money could no longer be applied
-- (the bill cancelled, or less due), for someone to refund through the gateway.
create table billing.upi_request (
  id                 uuid primary key,
  tenant_id          uuid not null references platform.tenant (id),
  bill_id            uuid not null,
  site_id            uuid not null,
  -- integration's request, which the gateway's confirmation names (guide §22.5).
  payment_request_id uuid not null,
  amount_paise       bigint not null,
  upi_uri            text not null,
  payee_vpa          text not null,
  payee_name         text not null,
  requested_at       timestamptz not null,
  requested_by       uuid not null,
  expires_at         timestamptz not null,
  status             text not null,
  settled_at         timestamptz,
  payment_id         uuid,
  cancelled_by       uuid,
  constraint upi_request_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint upi_request_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint upi_request_payment_fk foreign key (payment_id) references billing.payment (id),
  constraint upi_request_payment_request_key unique (tenant_id, payment_request_id),
  constraint upi_request_amount_positive check (amount_paise > 0),
  constraint upi_request_expires_after check (expires_at > requested_at),
  constraint upi_request_status_known check (status in ('waiting', 'paid', 'cancelled', 'unmatched')),
  constraint upi_request_payment_when_paid check ((status = 'paid') = (payment_id is not null)),
  constraint upi_request_settled_unless_waiting check ((status = 'waiting') = (settled_at is null)),
  constraint upi_request_cancelled_by_when_cancelled check (status = 'cancelled' or cancelled_by is null)
);

select platform.enable_tenant_isolation('billing.upi_request');
grant update on billing.upi_request to labos_app;

create unique index upi_request_one_waiting on billing.upi_request (tenant_id, bill_id) where status = 'waiting';

-- A payment through the gateway carries the gateway's UPI reference (UTR), as a UPI payment by hand
-- carries the one the desk copied; the two share the lab's unique references.
alter table billing.payment
  drop constraint payment_method_known,
  add constraint payment_method_known check (method in ('cash', 'upi', 'upi-gateway', 'advance')),
  drop constraint payment_reference_for_upi,
  add constraint payment_reference_for_upi check ((method in ('upi', 'upi-gateway')) = (reference is not null));
