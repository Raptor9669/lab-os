-- Each lab's own payment-gateway account, the UPI payments asked of it, and the webhooks it sends
-- (implementation guide §12.5, §22.5, ADR-062).

-- One connected at a time. Its secrets are sealed with the lab's keyset for this row (ADR-061). An
-- account replaced or disconnected stays, to verify the webhooks of the requests made under it.
create table integration.payment_account (
  id              uuid primary key,
  tenant_id       uuid not null references platform.tenant (id),
  provider        text not null,
  payee_vpa       text not null,
  payee_name      text not null,
  sealed_secrets  bytea not null,
  connected_at    timestamptz not null,
  connected_by    uuid not null,
  disconnected_at timestamptz,
  disconnected_by uuid,
  constraint payment_account_tenant_key unique (tenant_id, id),
  constraint payment_account_provider_known check (provider in ('simulator')),
  constraint payment_account_payee_vpa_format check (payee_vpa ~ '^[A-Za-z0-9._-]{2,100}@[A-Za-z][A-Za-z0-9.-]{1,63}$'),
  constraint payment_account_payee_name_length check (char_length(payee_name) between 1 and 100),
  constraint payment_account_disconnected_by_when_disconnected check (disconnected_at is not null or disconnected_by is null),
  constraint payment_account_disconnected_after check (disconnected_at >= connected_at)
);
select platform.enable_tenant_isolation('integration.payment_account');
create unique index payment_account_one_connected on integration.payment_account (tenant_id) where disconnected_at is null;

-- A UPI payment of an exact amount, asked of the account for the caller's reference: once per reference.
-- Paid even after it is cancelled, when the gateway took the money anyway.
create table integration.payment_request (
  id               uuid primary key,
  tenant_id        uuid not null references platform.tenant (id),
  account_id       uuid not null,
  reference        text not null,
  amount_paise     bigint not null,
  gateway_order_id text not null,
  upi_uri          text not null,
  requested_at     timestamptz not null,
  expires_at       timestamptz not null,
  status           text not null,
  cancelled_at     timestamptz,
  paid_at          timestamptz,
  utr              text,
  constraint payment_request_account_fk foreign key (tenant_id, account_id) references integration.payment_account (tenant_id, id),
  constraint payment_request_reference_key unique (tenant_id, reference),
  constraint payment_request_order_key unique (account_id, gateway_order_id),
  constraint payment_request_reference_length check (char_length(reference) between 1 and 200),
  constraint payment_request_amount_positive check (amount_paise > 0),
  constraint payment_request_order_length check (char_length(gateway_order_id) between 1 and 100),
  constraint payment_request_upi_uri_format check (upi_uri like 'upi://pay?%' and char_length(upi_uri) <= 1000),
  constraint payment_request_expires_after check (expires_at > requested_at),
  constraint payment_request_status_known check (status in ('open', 'paid', 'cancelled')),
  constraint payment_request_paid_with_utr check ((status = 'paid') = (paid_at is not null and utr is not null)),
  constraint payment_request_utr_format check (utr ~ '^[A-Z0-9]{6,35}$')
);
select platform.enable_tenant_isolation('integration.payment_request');

-- Each webhook event once per account, whatever became of it: a repeat is acknowledged and ignored.
create table integration.webhook_inbox (
  tenant_id   uuid not null references platform.tenant (id),
  account_id  uuid not null,
  event_id    text not null,
  received_at timestamptz not null,
  outcome     text not null,
  primary key (tenant_id, account_id, event_id),
  constraint webhook_inbox_account_fk foreign key (tenant_id, account_id) references integration.payment_account (tenant_id, id),
  constraint webhook_inbox_event_id_length check (char_length(event_id) between 1 and 200),
  constraint webhook_inbox_outcome_known check (outcome in ('confirmed', 'ignored', 'unknown-order', 'mismatched'))
);
select platform.enable_tenant_isolation('integration.webhook_inbox');
