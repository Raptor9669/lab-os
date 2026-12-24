# ADR-138: What our support team looks at is audited

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-089, implementation guide §8.5. Requirement REQ-SAAS-009

## Context

A support session lets our team read a lab's screens. The lab could see that a session took place, but not what was
opened in it, because most readings aren't audited.

## Decision

1. **Every request of a support session is recorded** in the lab's own audit trail as `platform.support.viewed`, with the
   operation, the kind of record and the IDs in the address.
2. **What was searched for is never recorded,** because it can be a patient's name or mobile number.
3. **It is recorded before it is answered.** If it can't be recorded, it isn't shown.
4. **One place does this for all modules,** after the permission check, so a new screen is covered without being told to.

## Consequences

- A screen that makes several requests leaves several events. That is acceptable, since sessions are short and rare.
- The lab's own staff aren't recorded this way. Their readings of reports, results and prescriptions already are.

## Alternatives considered

- **Each module recording its own.** Rejected: one that forgot would go unnoticed.
- **Recording only sensitive screens.** Rejected: the lab should see everything our team saw.
