-- Escalating an overdue critical alert by SMS (ADR-088): the lab's optional escalation contact,
-- and on each alert the one message it sent them and when.

alter table results.critical_policy
  add column escalation_name   text,
  add column escalation_mobile text,
  add constraint critical_policy_escalation_whole check ((escalation_name is null) = (escalation_mobile is null)),
  add constraint critical_policy_escalation_name_check check (length(escalation_name) between 1 and 100),
  add constraint critical_policy_escalation_mobile_check check (escalation_mobile ~ '^[6-9][0-9]{9}$');

grant update (escalation_name, escalation_mobile) on results.critical_policy to labos_app;

alter table results.critical_alert
  add column escalated_at          timestamptz,
  add column escalation_message_id uuid,
  add constraint critical_alert_escalated check (
    (escalated_at is null) = (escalation_message_id is null) and (escalated_at is null or escalated_at >= due_at)
  );

grant update (escalated_at, escalation_message_id) on results.critical_alert to labos_app;
