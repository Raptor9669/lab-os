-- Card payments on the lab's card machine and bank transfers (NEFT, RTGS or IMPS), recorded by hand
-- with their reference (REQ-BILL-018, ADR-120), and card money in the day-end close.

-- A card payment's reference is the 12-digit retrieval reference number on the charge slip; a bank
-- transfer's is its UTR. Neither format takes a card's number.
alter table billing.payment
  drop constraint payment_method_known,
  add constraint payment_method_known
    check (method in ('cash', 'upi', 'upi-gateway', 'card', 'bank-transfer', 'advance')),
  drop constraint payment_reference_for_upi,
  add constraint payment_reference_by_method check ((method in ('cash', 'advance')) = (reference is null)),
  add constraint payment_card_reference check (method <> 'card' or reference ~ '^[0-9]{12}$'),
  add constraint payment_bank_reference
    check (method <> 'bank-transfer' or reference ~ '^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$');

alter table billing.advance
  drop constraint advance_method_known,
  add constraint advance_method_known check (method in ('cash', 'upi', 'card', 'bank-transfer')),
  drop constraint advance_reference_for_upi,
  add constraint advance_reference_by_method check ((method = 'cash') = (reference is null)),
  add constraint advance_card_reference check (method <> 'card' or reference ~ '^[0-9]{12}$'),
  add constraint advance_bank_reference
    check (method <> 'bank-transfer' or reference ~ '^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$');

alter table billing.refund
  drop constraint refund_method_known,
  add constraint refund_method_known check (method in ('cash', 'upi', 'card', 'bank-transfer'));

-- A close made before today had none of either.
alter table billing.day_close
  add column card_in_paise      bigint not null default 0,
  add column card_out_paise     bigint not null default 0,
  add column counted_card_paise bigint not null default 0,
  -- Bank transfers they recorded and gave back: shown, and checked against the bank's statement, not counted.
  add column bank_in_paise      bigint not null default 0,
  add column bank_out_paise     bigint not null default 0,
  add constraint day_close_card_and_bank_amounts check (
    card_in_paise >= 0 and card_out_paise >= 0 and bank_in_paise >= 0 and bank_out_paise >= 0
    and counted_card_paise between 0 and 10000000000
  ),
  drop constraint day_close_reason_when_different,
  add constraint day_close_reason_when_different check (
    (reason is not null) = (
      counted_cash_paise <> cash_in_paise - cash_out_paise
      or counted_upi_paise <> upi_in_paise - upi_out_paise
      or counted_card_paise <> card_in_paise - card_out_paise
    )
  );

alter table billing.day_close
  alter column card_in_paise drop default,
  alter column card_out_paise drop default,
  alter column counted_card_paise drop default,
  alter column bank_in_paise drop default,
  alter column bank_out_paise drop default;
