-- The worklist finds a sample's tests by its sample ID, as scanned from its label.
create index test_result_sample_idx on results.test_result (tenant_id, sample_id);
