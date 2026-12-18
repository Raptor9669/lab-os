-- When the lab received each test's sample, as the report shows it (ADR-065): an aliquot keeps its
-- first sample's receipt, while its acceptance is when it was poured. Results made before this
-- recorded only the acceptance, which followed the receipt at the bench; it stands in for it.
alter table results.test_result add column received_at timestamptz;
update results.test_result set received_at = accepted_at;
alter table results.test_result alter column received_at set not null;
alter table results.test_result add constraint test_result_received_first check (received_at <= accepted_at);
