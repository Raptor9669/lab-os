-- The unit an analyzer's values are in when its messages carry none, as the lab admin found it set and
-- the signatory approved it with the mapping (REQ-INST-016, ADR-127). Null: nobody has said.
alter table instruments.test_mapping
  add column unit_when_none text,
  add constraint test_mapping_unit_when_none_check check (length(unit_when_none) between 1 and 40);
