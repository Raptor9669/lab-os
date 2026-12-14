-- Patients act on their own record through links the lab gives them, such as a consent invitation,
-- and the audit trail names them as the actor (ADR-031).
--
-- The new check is added unvalidated and then validated, so existing rows are checked without
-- blocking writes to the audit trail (implementation guide §6.1).
alter table platform.audit_event drop constraint audit_event_actor_type_check;

alter table platform.audit_event add constraint audit_event_actor_type_check
  check (actor_type in ('user', 'support', 'system', 'device', 'patient')) not valid;

alter table platform.audit_event validate constraint audit_event_actor_type_check;
