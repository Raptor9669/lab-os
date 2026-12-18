-- LIS verification (ADR-085) picks, for each test, the test results validated at a site in a period.
create index test_result_verification_idx on results.test_result (tenant_id, site_id, test_id, validated_at)
  where status = 'validated';
