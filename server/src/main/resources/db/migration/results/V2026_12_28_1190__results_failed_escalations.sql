-- When the SMS that escalates an overdue critical alert fails for good (ADR-146): the lab's second
-- contact, and on each alert what became of each message.

alter table results.critical_policy
  add column second_escalation_name   text,
  add column second_escalation_mobile text,
  add constraint critical_policy_second_escalation_whole check (
    (second_escalation_name is null) = (second_escalation_mobile is null)
    -- The second is tried only once the first has failed, so there is always a first.
    and (second_escalation_name is null or escalation_name is not null)
  ),
  add constraint critical_policy_second_escalation_name_check check (length(second_escalation_name) between 1 and 100),
  add constraint critical_policy_second_escalation_mobile_check check (second_escalation_mobile ~ '^[6-9][0-9]{9}$');

grant update (second_escalation_name, second_escalation_mobile) on results.critical_policy to labos_app;

alter table results.critical_alert
  add column escalation_failed_at        timestamptz,
  add column second_escalated_at         timestamptz,
  add column second_escalation_message_id uuid,
  add column second_escalation_failed_at timestamptz,
  add constraint critical_alert_escalation_failed check (escalation_failed_at is null or escalated_at is not null),
  add constraint critical_alert_second_escalated check (
    (second_escalated_at is null) = (second_escalation_message_id is null)
    and (second_escalated_at is null or escalation_failed_at is not null)
    and (second_escalation_failed_at is null or second_escalated_at is not null)
  );

grant update (escalation_failed_at, second_escalated_at, second_escalation_message_id, second_escalation_failed_at)
  on results.critical_alert to labos_app;

-- A failed message finds the alert it was about.
create unique index critical_alert_escalation_message_idx
  on results.critical_alert (tenant_id, escalation_message_id) where escalation_message_id is not null;
create unique index critical_alert_second_escalation_message_idx
  on results.critical_alert (tenant_id, second_escalation_message_id) where second_escalation_message_id is not null;
