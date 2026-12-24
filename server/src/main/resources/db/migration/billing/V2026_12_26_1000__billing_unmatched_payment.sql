-- Money the gateway took for a bill's UPI QR that could no longer be applied to it (REQ-BILL-016,
-- ADR-062), kept until someone gives it back at the gateway and records the gateway's refund here.
-- One a QR, so it goes by the QR's ID.
create table billing.unmatched_payment (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  bill_id          uuid not null,
  site_id          uuid not null,
  amount_paise     bigint not null,
  -- The gateway's UPI reference (UTR), to find the payment by at the gateway.
  upi_reference    text not null,
  paid_at          timestamptz not null,
  reason           text not null,
  found_at         timestamptz not null,
  -- The gateway's own reference for its refund.
  refund_reference text,
  refunded_at      timestamptz,
  refunded_by      uuid,
  version          integer not null default 1,
  constraint unmatched_payment_upi_request_fk foreign key (id) references billing.upi_request (id),
  constraint unmatched_payment_bill_fk foreign key (tenant_id, bill_id) references billing.bill (tenant_id, id),
  constraint unmatched_payment_site_fk foreign key (tenant_id, site_id) references platform.site (tenant_id, id),
  constraint unmatched_payment_refund_reference_key unique (tenant_id, refund_reference),
  constraint unmatched_payment_amount_positive check (amount_paise > 0),
  constraint unmatched_payment_reason_known
    check (reason in ('bill-cancelled', 'cancellation-waiting', 'more-than-due', 'reference-used')),
  constraint unmatched_payment_refund_reference_length check (length(refund_reference) between 1 and 100),
  constraint unmatched_payment_refunded_whole
    check ((refunded_at is null) = (refund_reference is null) and (refunded_at is null) = (refunded_by is null))
);

select platform.enable_tenant_isolation('billing.unmatched_payment');
grant update (refund_reference, refunded_at, refunded_by, version) on billing.unmatched_payment to labos_app;

create index unmatched_payment_waiting on billing.unmatched_payment (tenant_id, found_at) where refunded_at is null;
