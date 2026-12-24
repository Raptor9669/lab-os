-- Putting a bill or a payment right (ADR-139). A refund says what kind it is: money given back, a bill
-- cancelled with its tests, a bill cancelled to be billed again, a payment that never came or was
-- typed wrong, or a credit that lowers what is due. Each is asked for, approved, counted and audited
-- as refunds already are.
alter table billing.refund
  add column kind text,
  add column payment_id uuid,
  -- Whose day at the desk the money counts in (ADR-056): who hands it back.
  add column counts_for uuid;

update billing.refund
   set kind = case when cancels_bill then 'cancellation' else 'refund' end,
       counts_for = requested_by;

drop index billing.refund_cancellation_idx;
drop index billing.refund_requested_by_idx;

alter table billing.refund
  alter column kind set not null,
  alter column counts_for set not null,
  drop constraint refund_cancels_a_bill,
  drop constraint refund_amount,
  drop constraint refund_method_when_money,
  drop constraint refund_method_known,
  drop constraint refund_numbered,
  drop column cancels_bill,
  add constraint refund_kind_known check (kind in ('refund', 'cancellation', 'rebill', 'reversal', 'credit')),
  add constraint refund_kind_of_a_bill check (kind = 'refund' or bill_id is not null),
  add constraint refund_reverses_a_payment check ((kind = 'reversal') = (payment_id is not null)),
  -- A bill to be billed again keeps its money for the new one, as an advance, so its row gives nothing back.
  add constraint refund_amount check (
    case kind
      when 'cancellation' then amount_paise between 0 and 100000000
      when 'rebill' then amount_paise = 0
      else amount_paise between 1 and 100000000
    end
  ),
  add constraint refund_method_when_money check ((method is not null) = (amount_paise > 0 and kind <> 'credit')),
  add constraint refund_method_known check (
    method in ('cash', 'upi', 'card', 'bank-transfer') or (kind = 'reversal' and method = 'advance')
  ),
  -- A receipt or a credit note is numbered; a reversal gives the payer nothing to keep.
  add constraint refund_numbered check (
    (number is null) = (financial_year is null)
    and (number is not null) = (status = 'issued' and amount_paise > 0 and kind <> 'reversal')
  ),
  add constraint refund_counts_for_fk foreign key (tenant_id, counts_for) references platform.app_user (tenant_id, id);

grant update (counts_for) on billing.refund to labos_app;

create unique index refund_cancellation_idx on billing.refund (tenant_id, bill_id)
  where kind in ('cancellation', 'rebill') and status = 'issued';
create index refund_counts_for_idx on billing.refund (tenant_id, counts_for, decided_at) where status = 'issued';

-- A reversed payment stays, marked, and pays nothing from then on; its reference may be recorded again.
alter table billing.payment
  add constraint payment_tenant_id_key unique (tenant_id, id),
  add column reversed_at timestamptz,
  add constraint payment_reversed_after check (reversed_at >= received_at),
  drop constraint payment_reference_key,
  drop constraint payment_from_payer_receipt,
  add constraint payment_from_payer_receipt check (
    case
      when method in ('cheque', 'tax-deducted') then payer_receipt_id is not null
      when method in ('bank-transfer', 'upi', 'card') then true
      else payer_receipt_id is null
    end
  );
grant update (reversed_at) on billing.payment to labos_app;

create unique index payment_reference_key on billing.payment (tenant_id, reference) where reversed_at is null;
create unique index refund_payment_reversed_idx on billing.refund (tenant_id, payment_id)
  where kind = 'reversal' and status in ('pending', 'issued');
create index payment_reversed_idx on billing.payment (tenant_id, received_by, reversed_at) where reversed_at is not null;

alter table billing.refund
  add constraint refund_payment_fk foreign key (tenant_id, payment_id) references billing.payment (tenant_id, id);

-- What was paid on a bill cancelled to be billed again waits for the new bill as an advance: money
-- the lab already had, so it is counted in no day.
alter table billing.advance
  add column from_bill_id uuid,
  add constraint advance_from_bill_fk foreign key (tenant_id, from_bill_id) references billing.bill (tenant_id, id)
    on delete set null (from_bill_id),
  drop constraint advance_method_known,
  add constraint advance_method_known check (method in ('cash', 'upi', 'card', 'bank-transfer', 'moved')),
  drop constraint advance_reference_by_method,
  add constraint advance_reference_by_method check ((method in ('cash', 'moved')) = (reference is null)),
  add constraint advance_from_bill_when_moved check (from_bill_id is null or method = 'moved');
create index advance_from_bill_idx on billing.advance (tenant_id, from_bill_id) where from_bill_id is not null;

-- The bill it was issued in place of, which it names.
alter table billing.bill
  add column replaces_bill_id uuid,
  add column replaces_number text,
  add constraint bill_replaces_fk foreign key (tenant_id, replaces_bill_id) references billing.bill (tenant_id, id)
    on delete set null (replaces_bill_id),
  add constraint bill_replaces_named check (replaces_bill_id is null or replaces_number is not null);
create index bill_replaces_idx on billing.bill (tenant_id, replaces_bill_id) where replaces_bill_id is not null;

-- One UPI or card payment may cover several bills, as a couple's (ADR-139), and tax learned of later
-- is recorded alone. Money put on the wrong bills, or a cheque the bank took back, is reversed whole.
alter table billing.payer_receipt
  alter column reference drop not null,
  add column reversed_at timestamptz,
  add column reversed_by uuid,
  drop constraint payer_receipt_method_known,
  add constraint payer_receipt_method_known check (method in ('bank-transfer', 'cheque', 'upi', 'card', 'tax-deducted')),
  drop constraint payer_receipt_reference_format,
  add constraint payer_receipt_reference_format check (
    case method
      when 'cheque' then reference ~ '^[0-9]{6}$'
      when 'upi' then reference ~ '^[A-Z0-9]{6,35}$'
      when 'card' then reference ~ '^[0-9]{12}$'
      when 'tax-deducted' then reference is null
      else reference ~ '^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$'
    end
  ),
  add constraint payer_receipt_reference_for_money check ((method = 'tax-deducted') = (reference is null)),
  drop constraint payer_receipt_amounts,
  add constraint payer_receipt_amounts check (
    tax_paise >= 0 and (money_paise > 0 or (method = 'tax-deducted' and money_paise = 0 and tax_paise > 0))
  ),
  drop constraint payer_receipt_status_known,
  add constraint payer_receipt_status_known check (status in ('waiting', 'recorded', 'returned', 'reversed')),
  drop constraint payer_receipt_cheque_waits,
  add constraint payer_receipt_cheque_waits check (method = 'cheque' or status in ('recorded', 'reversed')),
  drop constraint payer_receipt_return_reason,
  add constraint payer_receipt_return_reason check ((status in ('returned', 'reversed')) = (return_reason is not null)),
  add constraint payer_receipt_reversed_whole check (
    (status = 'reversed') = (reversed_at is not null) and (reversed_at is null) = (reversed_by is null)
  ),
  drop constraint payer_receipt_certificate_for_tax,
  add constraint payer_receipt_certificate_for_tax check (
    tax_certificate is null or (tax_paise > 0 and status in ('recorded', 'reversed'))
  );
grant update (reversed_at, reversed_by) on billing.payer_receipt to labos_app;

drop index billing.payer_receipt_transfer_key;
create unique index payer_receipt_transfer_key on billing.payer_receipt (tenant_id, reference)
  where method in ('bank-transfer', 'upi', 'card') and status <> 'reversed';
drop index billing.payer_receipt_cheque_key;
create unique index payer_receipt_cheque_key on billing.payer_receipt (tenant_id, lower(bank_name), reference)
  where method = 'cheque' and status not in ('returned', 'reversed');

-- A day at the desk may start with a float and end with cash banked or handed over, and someone who
-- can't close their own is closed for by a supervisor, who says why.
alter table billing.day_close
  add column closed_by uuid,
  add column opening_float_paise bigint not null default 0,
  add column banked_cash_paise bigint not null default 0,
  add column handed_over_paise bigint not null default 0,
  add column handed_over_to uuid;

update billing.day_close set closed_by = user_id;

alter table billing.day_close
  alter column closed_by set not null,
  add constraint day_close_closed_by_fk foreign key (tenant_id, closed_by) references platform.app_user (tenant_id, id),
  add constraint day_close_handed_over_to_fk foreign key (tenant_id, handed_over_to) references platform.app_user (tenant_id, id),
  add constraint day_close_cash_kept check (
    opening_float_paise between 0 and 10000000000 and banked_cash_paise >= 0 and handed_over_paise >= 0
    and banked_cash_paise + handed_over_paise <= counted_cash_paise
  ),
  drop constraint day_close_reason_when_different,
  add constraint day_close_reason_when_different check (
    (reason is not null) = (
      closed_by <> user_id
      or counted_cash_paise <> opening_float_paise + cash_in_paise - cash_out_paise
      or counted_upi_paise <> upi_in_paise - upi_out_paise
      or counted_card_paise <> card_in_paise - card_out_paise
    )
  ),
  add constraint day_close_handed_over_to_someone check ((handed_over_paise > 0) = (handed_over_to is not null));

-- MIS counts a reversed payment as given back on the day it was reversed, and money moved between
-- bills not at all.
create or replace view billing.rpt_collection with (security_invoker = true) as
select b.tenant_id, b.site_id, p.method, p.amount_paise as taken_paise, 0::bigint as refunded_paise, p.received_at as at
  from billing.payment p
  join billing.bill b on b.tenant_id = p.tenant_id and b.id = p.bill_id
 where p.method not in ('advance', 'tax-deducted')
union all
select b.tenant_id, b.site_id, p.method, 0, p.amount_paise, p.reversed_at
  from billing.payment p
  join billing.bill b on b.tenant_id = p.tenant_id and b.id = p.bill_id
 where p.method not in ('advance', 'tax-deducted') and p.reversed_at is not null
union all
select tenant_id, site_id, method, amount_paise, 0, received_at
  from billing.advance
 where method <> 'moved'
union all
select tenant_id, site_id, method, 0, amount_paise, decided_at
  from billing.refund
 where status = 'issued' and amount_paise > 0 and kind in ('refund', 'cancellation');
