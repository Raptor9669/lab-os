-- A sample rejected after acceptance (ADR-102): each unfinished test result on it is set aside as
-- sample-rejected, with its values, and the recollected sample gets a new one. So an order item
-- has one test result in use, and any number set aside.

alter table results.test_result
  drop constraint test_result_status_check,
  add constraint test_result_status_check
    check (status in ('in-process', 'to-validate', 'validated', 'cancelled', 'sample-rejected')),
  drop constraint test_result_order_item_key;

create unique index test_result_order_item_key on results.test_result (tenant_id, order_item_id)
  where status <> 'sample-rejected';
