# ADR-088: Escalating an overdue critical alert by text message

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-068 (its consequence "messages to an escalation contact come with October's SMS
  delivery"), implementation guide §22.1 (`results` may depend on `integration`)
- **Changed by:** ADR-146, which adds a second contact, and shows what became of each message

## Context

ADR-068 marks an open critical alert overdue once its call time has passed, and shows it first on
the critical-calls board. A board helps only someone looking at it. At night, or on a busy bench, an
overdue alert should reach the person the lab names to act on it, such as the pathologist on call.
SMS delivery now exists (guide §12).

## Decision

**An escalation contact.** The lab admin may name one escalation contact in the critical policy,
beside the call time (`results.critical-policy.manage`): a name of at most 100 characters and an
Indian mobile number. It is optional; without one, nothing is sent and the board stays the only
signal. Changing or removing it is audited with the call time.

**When.** Opening an alert schedules one task at its due time, in the same transaction, naming the
alert's tenant. When it runs, if the alert is still open and a contact is set, the contact gets one
SMS, and the alert records the message and when it went. An alert closed in time, replaced, or
escalated already is left alone, so the task may safely run twice. A contact set after an alert
opened, before its due time, still gets that alert's message, because the task reads the policy
when it runs.

**What it says.** The template `results.critical-overdue`: the lab's name, the visit number, the
site and the call time in minutes. It never names the patient, the test or the value, so the message
discloses nothing clinical, and nothing sensitive (ADR-079), to whoever reads the phone. The contact
opens the critical-calls board to act.

**To staff, not patients.** The contact is the lab's own staff, so no patient consent applies, and
the message carries no privacy link. It goes in English.

## Consequences

- `results` depends on `integration` for messages, above it in guide §22.1.
- Labs register one more DLT template, as a service message to their own staff.
- One contact serves the whole lab; a contact per site, or a chain of contacts, can follow if
  pilots ask.
