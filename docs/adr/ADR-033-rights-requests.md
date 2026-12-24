# ADR-033: Rights requests: identity checks, deadlines and outcomes

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.8 (rights requests) and §22.3 (the retention schedule's first API). Builds on ADR-030, ADR-031 and ADR-032
- **Changed by:** ADR-150, which lists an open breach for whoever deals with it

## Context

Iteration 1a.3 (guide §19) adds requests for access, correction, erasure, nomination and
grievances, with identity checks and deadline timers. The DPDP Act gives these rights in §11
(access), §12 (correction and erasure), §13 (grievance redressal) and §14 (nomination). DPDP Rule
14 makes the lab publish how to make a request and what identifies the patient, and publish a
period for answering grievances of at most ninety days. It sets no period for the other requests.

Plan §4.7 says an erasure request can't remove a record another law requires the lab to keep: the
system logs the reason and tells the patient. The retention engine that deletes records (guide
§22.3) isn't built yet.

## Decision

- **A rights request** is a record of its own, `consent.rights_request`. It notes the type, how it
  reached the lab, when, the patient's words, the patient's language, its deadline, the identity
  check, and how it ended. It holds no more than the patient wrote; for a nomination it also holds
  the nominee's name, relationship and mobile number.
- **Where it starts.** Staff record a request made at the desk, by phone, by email or by letter.
  The patient makes one on their privacy page (ADR-032), whose new "Your rights" section says how,
  and how long the lab takes.
- **Who can do what.** Whoever takes consent can record a request (`consent.rights.open`). The lab
  admin works the requests: checks identity, answers and closes them, and sees the queue
  (`consent.rights.manage`). On the privacy page the patient acts with `consent.privacy.manage`.
- **The identity check** comes before any work, by one of two methods:
  - a one-time code sent to a number on the patient's record and entered back (ADR-030). The
    privacy page always uses this, when the request is made;
  - an identity document the staff saw at the desk. Only the document's kind is kept, never its
    number, so an Aadhaar number is never stored.

  A request that arrives by phone, email or letter waits, as `received`, until the patient's
  identity is checked. A request whose identity can't be checked can only be refused.
- **Each code confirms one thing**: a capture or a request. Where it was asked for, at the desk,
  through an invitation or on the privacy page, is where it works.
- **Deadlines.** A request is due a set period after it was received. The period is configured for
  each type, with a default of 30 days. A grievance's period can't exceed 90 days (Rule 14(3)).
  Seven days before a request is due it is escalated as due soon, and when it is due as overdue.
  Each escalation is a db-scheduler task the request schedules for itself, carrying its tenant,
  as message delivery does (guide §5.5). It is recorded once, audited, and published as
  `RightsRequestEscalated`. The admin's queue sorts by deadline and shows each request's timer.
- **Closing.** The admin closes a request as completed, partly completed or refused, with an
  answer to the patient. Each type has its own effect:
  - **Nomination:** completing it records the nominee, replacing any earlier one.
  - **Erasure:** each kind of record kept names its entry in the retention schedule, whose basis
    the patient is told. Deleting what may go is left to the retention engine.
  - **Access, correction and grievance:** the answer says what the lab did. Corrections are made
    on the patient's record itself.
- **The patient is told** by a message with a privacy link, when the request is received and when
  it is answered. The privacy page lists their requests, with each one's deadline and answer.
- **The retention schedule** of plan §4.7 becomes data the platform serves
  (`RetentionSchedule`), with each record type's period and basis in the patients' languages.
  Every entry is marked unconfirmed until counsel and the quality manager confirm it.
- **Events:** `RightsRequestOpened`, `RightsRequestClosed` and `RightsRequestEscalated`, with IDs
  and codes only.

## Consequences

- **Answers are text the admin writes**, shown on the privacy page behind its link. The answer
  says what was done, and the admin's screen warns against putting personal data in it. An access
  summary is given at the desk or sent to the patient by the lab, until the patient app exists.
- **No record is deleted yet.** An erasure request records what is kept and why; the deletion
  waits for the retention engine.
- **Correction needs the patient record to be editable**, which identity's "update" (guide §22.7)
  provides.
- **Periods are per deployment for now.** Each lab will set and publish its own periods with lab
  settings, and its notice must state the same.
- **Counsel reviews** the periods, the retention bases the patient is told, the new messages, and
  the procedure for nominees, which Rule 14(4) leaves to the lab's terms of service.

**If accepted:** update guide §22.8 and §22.3.
