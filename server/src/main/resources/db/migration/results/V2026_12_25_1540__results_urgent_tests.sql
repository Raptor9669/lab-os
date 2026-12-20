-- Whether the test's visit is urgent (plan §3.2), copied when the test result is made, as the
-- visit's priority never changes: the worklist lists urgent tests first.
alter table results.test_result add column urgent boolean not null default false;
