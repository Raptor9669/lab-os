-- Our own team acts on labs from the ops console, and each lab's audit trail names the operator as
-- the actor (ADR-035).
--
-- The new check is added unvalidated and then validated, so existing rows are checked without
-- blocking writes to the audit trail (implementation guide §6.1).
alter table platform.audit_event drop constraint audit_event_actor_type_check;

alter table platform.audit_event add constraint audit_event_actor_type_check
  check (actor_type in ('user', 'support', 'system', 'device', 'patient', 'operator')) not valid;

alter table platform.audit_event validate constraint audit_event_actor_type_check;
