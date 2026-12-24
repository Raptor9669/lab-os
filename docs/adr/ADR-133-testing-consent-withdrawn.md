# ADR-133: What happens when consent to testing is withdrawn

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-032, implementation guide §22.11. Requirement REQ-ORDR-021

## Context

The notice's first purpose is testing and reporting. A patient can withdraw it like any other, at the desk or from their
phone, and nothing followed: the visit went on, and nobody at the lab was told. The DPDP Act §6(6) asks that processing
which relies on a withdrawn consent stops within a reasonable time.

Stopping by machine is not safe. The sample may be on the analyzer, a test may be with another lab, and a critical value
may be waiting for its call.

## Decision

1. **The visit says so.** When the purpose `testing-and-reporting` is withdrawn, every visit of the person that has a
   test no signed report has carried is marked with when they withdrew. Merged records count as one person (ADR-059).
2. **The desk has a list.** Staff who cancel tests see those visits, the earliest withdrawn first, at their sites. They
   open the visit and cancel its tests, which stops them everywhere (ADR-100).
3. **Nothing stops on its own.** No test is cancelled, held or hidden by the withdrawal.
4. **It ends by itself.** A visit leaves the list when nothing is left to cancel, or when the patient consents again.
5. **A visit made afterwards isn't marked.** The patient came and asked for the tests, and the desk asks for their
   choices as usual.

## Consequences

- `orders` hears `ConsentGiven` and `ConsentWithdrawn`, and asks `Consents` how the consent stands, so an event heard
  twice or late changes nothing it shouldn't.
- If counsel's notice doesn't ask consent for testing, the purpose isn't in it and nothing is ever marked.
- A signed report is kept and delivered as before: withdrawing doesn't undo what was done.
- **For counsel to settle:** whether testing rests on consent at all or on a legitimate use (§7), how soon the tests must
  stop, and what is kept of a cancelled test.

## Alternatives considered

- **Cancelling the tests at once.** Rejected: a critical value could be lost, and the patient may have meant messages only.
- **Refusing to withdraw this purpose.** Rejected: the Act lets the patient withdraw at any time.
- **A task for the grievance officer.** Rejected: the desk cancels tests, and a second person would only pass it on.
