-- The rate card a bill's visit was priced on, and its reference, copied when the bill is issued
-- (REQ-BILL-006, ADR-051), so the bill reads the same for a scheme's claim whatever changes later.

alter table billing.bill
  add column rate_card_kind            text not null default 'walk_in',
  add column rate_card_name            text,
  add column rate_card_reference_label text,
  add column rate_card_reference       text;

alter table billing.bill alter column rate_card_kind drop default;

alter table billing.bill
  add constraint bill_rate_card_kind_known check (rate_card_kind in ('walk_in', 'scheme', 'corporate', 'b2b', 'camp')),
  add constraint bill_rate_card_named check ((rate_card_kind = 'walk_in') = (rate_card_name is null)),
  add constraint bill_rate_card_reference check (
    (rate_card_reference is null) = (rate_card_reference_label is null)
    and (rate_card_reference is null or rate_card_name is not null)
  );
