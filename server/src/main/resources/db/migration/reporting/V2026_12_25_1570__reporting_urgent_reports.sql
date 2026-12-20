-- The report queue lists an urgent visit's report first (REQ-REPT-031), as the results worklist
-- lists its tests (REQ-RSLT-024). The report copies the visit's priority when it starts, as a
-- visit's priority never changes. Reports started before this keep their place in the queue.
alter table reporting.report add column urgent boolean not null default false;

drop index reporting.report_queue_idx;
create index report_queue_idx on reporting.report (tenant_id, status, urgent desc, updated_at, id);
