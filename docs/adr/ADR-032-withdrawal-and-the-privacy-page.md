# ADR-032: Withdrawing consent at the desk or from a link in every message

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.8 (the privacy page and its links). Builds on ADR-030 and ADR-031
- **Changed by:** ADR-133, which lists the visits whose tests staff should cancel; ADR-140, which
  closes the privacy page links when a number
  leaves the record

## Context

Iteration 1a.3 (guide §19) makes withdrawing consent as easy as giving it (DPDP Act §6(4), plan
§4.2). The patient can withdraw at the desk, or through a link in every message the lab sends
them. ADR-030 already ends a consent record as `withdrawn` when the patient leaves its purpose
unticked on a new capture, and says a withdrawal without a capture ends records the same way.

Giving consent takes four steps: read the notice, tick purposes, send a code, and enter it.
Withdrawing must take no more (guide §22.8). The lab must also be able to show that consent was
given (DPDP Act §6(10)), which is why a capture needs a code. Withdrawing only stops processing,
so it needs less evidence.

## Decision

- **A withdrawal** is a record of its own, `consent.withdrawal`. It notes the patient, the
  channel, when, and who: the member of staff at the desk, or nobody when the patient used their
  link. Each consent record it ends cites it. A record ends once, as ADR-030 says, and
  `ConsentWithdrawn` names the withdrawal instead of a capture.
- **No code is needed to withdraw.** At the desk the staff member records the patient's request,
  and the audit trail names them. On the web, holding the link is enough. Either way it takes
  fewer steps than giving consent.
- **At the desk**, staff who can capture consent tick the purposes the patient withdraws and
  record it. The same permission covers both.
- **The privacy page** is a patient page (ADR-031) at `<patient pages>/p/<token>`. It shows the
  lab, the patient's initials and each purpose of the latest notice, with what they chose. Its
  only action now is withdrawing the purposes ticked; the rights requests of 1a.3 come next.
  - Its token is a patient link token. Its link, a `consent.privacy_link`, lasts a year, so an old
    message still works. Only the token's hash is kept, as for invitations.
  - A patient acting through it holds `consent.privacy.manage`, a permission for patients only.
- **A link in every message.** Every message to a patient about their care or their data carries
  a new privacy link. That includes the consent receipt and the withdrawal receipt now, and
  report delivery and reminders later. One-time codes don't: they stay short, with nothing to
  tap. Other modules get a link from `Consents.privacyLink(patient)`, inside their own
  transaction, and pass it as a link parameter of their message (ADR-031).
- **A receipt.** The patient is sent a receipt for a withdrawal, with a privacy link, to the
  number their latest capture was confirmed with, if it is still on their record.

## Consequences

- **A leaked or old link can withdraw consent.** The harm is limited: the lab stops something the
  patient agreed to, and the patient can consent again at the desk or from an invitation. The
  receipt tells them it happened.
- **Each message issues a row.** The privacy links grow with the messages sent: one row of a few
  hundred bytes per message, kept for its year and then for its retention period.
- **Messages get longer.** A link takes three DLT variables (ADR-031), so the receipt may take
  two SMS parts.
- **Counsel reviews** the new and changed message texts, and whether a year is the right lifetime
  for a privacy link.

**If accepted:** update guide §22.8.
