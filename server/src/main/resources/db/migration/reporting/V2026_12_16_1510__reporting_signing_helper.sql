-- Signing through the signatory's signing helper, and the presence rule (REQ-REPT-010,
-- REQ-REPT-011, ADR-049).

-- A batch goes to one of the signatory's helpers, and only that helper may sign it. It closes as
-- declined when the helper didn't sign it, and as failed when the server refused what it sent,
-- with the reason either way.
alter table reporting.sign_batch drop constraint sign_batch_status_check;
alter table reporting.sign_batch add constraint sign_batch_status_check
  check (status in ('open', 'completed', 'lapsed', 'declined', 'failed'));

alter table reporting.sign_batch add column helper_id uuid;
alter table reporting.sign_batch add column reason text;
alter table reporting.sign_batch add constraint sign_batch_reason_check check ((reason is not null) = (status in ('declined', 'failed')));
grant update (reason) on reporting.sign_batch to labos_app;

-- Evidence that the signatory was at the report's site when the batch was made (plan §11): one of
-- the site's Lab Connect agents was connected from the same network address as their helper.
alter table reporting.sign_batch_item add column presence_agent_id uuid;
alter table reporting.sign_batch_item add column presence_address text;
alter table reporting.sign_batch_item add constraint sign_batch_item_presence_check
  check ((presence_agent_id is null) = (presence_address is null));

-- The same on each signed version, with the helper that signed it and the presence rule its site's
-- rule-pack set. Versions signed before helpers have none of them.
alter table reporting.report_version add column helper_id uuid;
alter table reporting.report_version add column presence_rule text;
alter table reporting.report_version add column presence_agent_id uuid;
alter table reporting.report_version add column presence_address text;
alter table reporting.report_version add constraint report_version_presence_rule_check
  check (presence_rule is null or presence_rule in ('on_site', 'recorded'));
alter table reporting.report_version add constraint report_version_presence_check
  check ((presence_agent_id is null) = (presence_address is null) and (presence_agent_id is null or presence_rule is not null));
alter table reporting.report_version add constraint report_version_helper_check check ((helper_id is null) = (presence_rule is null));
