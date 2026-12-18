-- Calculated parameters (implementation guide §22.16, ADR-071): a value worked out from others of
-- its test is a revision from the source calculated, and keeps the formula that gave it. The
-- version the formula is in is the test result's own.

alter table results.result_revision
  add column formula text,
  drop constraint result_revision_source_check,
  add constraint result_revision_source_check check (source in ('analyzer', 'manual', 'calculated')),
  add constraint result_revision_calculated check ((source = 'calculated') = (formula is not null)),
  add constraint result_revision_formula_check check (length(formula) between 1 and 200);
