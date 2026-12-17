-- A sensitive test, such as HIV, a genetic test or one PCPNDT flags (plan §3.5, ADR-050): its report
-- is never sent by WhatsApp or SMS on its own. Saved with a version, so the pathologist approves it;
-- every version approved before is not sensitive until a new one says so.
alter table catalog.test_version
  add column sensitive boolean not null default false;
