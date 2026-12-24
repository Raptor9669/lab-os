-- How an analyzer spells the parameter's unit, as the signatory approved it with the mapping (REQ-INST-018), one code for
-- tests taken at different times (REQ-INST-019), work that was dropped (REQ-INST-020), and values taken back from a test
-- (REQ-RSLT-033), all of ADR-144.
alter table instruments.test_mapping
  -- The parameter's unit when the mapping was drafted: what the spellings stand for.
  add column unit text,
  add column unit_spellings text[] not null default '{}',
  add constraint test_mapping_unit_check check (length(unit) between 1 and 40),
  add constraint test_mapping_unit_spellings_check check (
    cardinality(unit_spellings) <= 5 and (unit is not null or cardinality(unit_spellings) = 0)
  );
update instruments.test_mapping set unit = unit_when_none where unit_when_none is not null;

-- An analyzer may send one code for several tests: the tube says which.
drop index instruments.test_mapping_code_key;
create unique index test_mapping_code_key on instruments.test_mapping (tenant_id, analyzer_id, code, test_id) where status <> 'retired';

alter table instruments.accepted_test add column dropped_at timestamptz;
grant update (dropped_at) on instruments.accepted_test to labos_app;
create index accepted_test_order_item_idx on instruments.accepted_test (tenant_id, order_item_id);

alter table instruments.instrument_result
  add column taken_back_at timestamptz,
  drop constraint instrument_result_outcome_check,
  add constraint instrument_result_outcome_check check (
    outcome in ('received', 'held', 'unmatched', 'unmapped', 'not-ordered', 'ambiguous', 'quality-control', 'dismissed')
  );
grant update (taken_back_at) on instruments.instrument_result to labos_app;
