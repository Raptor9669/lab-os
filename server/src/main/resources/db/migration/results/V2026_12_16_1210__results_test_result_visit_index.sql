-- Reports read a visit's test results (ADR-046).
create index test_result_visit_idx on results.test_result (tenant_id, visit_id);
