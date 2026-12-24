# ADR-031: Consent on the patient's own phone: invitations, patient links and the patient actor

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §6.6 (actor types), §8.4 (permissions patients hold), §12.3 (links in SMS). Builds on ADR-013 and ADR-030
- **Changed by:** ADR-132, which has a parent or guardian answer on their own phone for a child; ADR-140, which
  closes an open invitation when a number
  leaves the record

## Context

Iteration 1a.2 (guide §19) captures consent at the desk, on the patient's own phone through a QR
code, or on the web. ADR-030 records the channels (`desk`, `qr`, `web`) and leaves no member of
staff on a capture the patient made alone. Public patient pages are rendered on the server with
Thymeleaf and keep no tokens in the browser (ADR-013, guide §9.1).

Four things have no answer yet:
- **The tenant.** A public page has no session to name the lab, but every tenant table has
  row-level security, so the server has to know the tenant before its first query.
- **The actor.** The audit trail names an actor for every event (guide §6.6). Its actor types are
  user, support, system and device, and none of them is a patient.
- **Permissions.** The policy layer gives permissions only to staff roles (guide §8.4).
- **Links in SMS.** A DLT template variable holds at most 30 characters, so a link spans several
  adjacent variables. Each lab also whitelists the link's domain as a call to action
  (guide §12.3).

## Decision

- **Invitations.** The desk invites a patient to choose on their own phone with a
  `consent.invitation`. There are two kinds:
  - `qr`: the desk's screen shows a QR code. It lasts 30 minutes and is for a patient at the
    counter.
  - `web`: a link goes by SMS or WhatsApp to a mobile number on the patient's record. It lasts
    7 days.

  Only staff who may capture consent can invite. An invitation backs one capture. Issuing a new
  invitation closes the patient's open one, so only the latest link works.
- **Patient links.** A link is `<patient pages>/c/<token>`.
  - The token is 43 base64url characters: the tenant's ID, then 128 random bits. Only a SHA-256 of
    the token is stored.
  - The server reads the tenant from the token and sets it before any query. Row-level security
    then applies exactly as it does for staff, and no global table maps tokens to tenants.
  - The format lives in `platform`, so the report links of guide §10.6 can use it too.
  - The alternative was a 22-character token, with a global table from the token's hash to the
    tenant. That gives a shorter link, but a table outside row-level security that every patient
    link would depend on.
- **The patient actor.** A new actor type, `patient`, is the patient, or whoever holds the link
  for them, acting on their own record through a patient link.
  - The token is the credential. The page resolves it to its invitation, then runs as the
    invitation's tenant and patient, so the patient is never taken from the request.
  - A permission can be marked as one that patients hold, such as `consent.invitation.answer`.
    No staff role holds those, and patients hold nothing else.
  - Codes and captures made this way cite the invitation and name no member of staff.
- **The pages.** They are in the notice's languages, English and Hindi to start with, and work
  without JavaScript.
  - The patient reads the notice and ticks purposes. They then pick a number on their record,
    shown only by its last four digits, and SMS or WhatsApp. They enter the code and see a
    receipt.
  - The pages show the lab's name and the patient's initials, never the full name or a whole
    number.
  - No session is created and no cookie is set, so nothing is kept in the browser. Forms post
    back without a CSRF token: there is no ambient credential for another site to ride on, since
    the credential is in the page's own address, which another site can't read.
  - Headers are the staff web's: a strict CSP, HSTS and no framing. On top of those,
    `Referrer-Policy: no-referrer` keeps the token out of any Referer, and `Cache-Control:
    no-store` keeps the pages out of caches.
- **Rate limits.** Bucket4j limits opening links, sending codes and checking codes, per client
  address (guide §8.7). The database's limits per patient and per code still apply (ADR-030). The
  buckets live in each server task's memory, so they are a backstop behind AWS WAF, not a
  replacement for it.
- **Links in messages.** A message template names its link parameters. A link holds at most 90
  characters, and is registered on DLT as three adjacent `{#var#}`. The patient pages' domain is
  whitelisted as the call to action for each lab's sender (guide §12.3).
- **At the desk.** A screen offers the QR code or a link sent to the patient's phone, and shows
  when the patient has recorded their choices.

## Consequences

- **A leaked link** opens the page and can send codes, but only to numbers on the patient's
  record. Recording choices needs a code, so the code is still the evidence.
- **The QR code is drawn on the server** with qrcodegen (MIT). The report renderer will need the
  same for its verification QR codes (guide §10.6).
- **Limits per address trust the load balancer.** The server takes the client's address from the
  entry the load balancer adds to `X-Forwarded-For`, never from the client's own (ADR-107). WAF's
  limits apply as well.
- **Lifetimes are fixed for every lab**: 30 minutes and 7 days. They become each lab's settings if
  labs ask.
- **The invitation's text message** needs a Hindi reader's review. Each lab also registers it on
  DLT and WhatsApp before go-live, like the code and the receipt (ADR-030).

**If accepted:** update guide §6.6, §8.4 and §12.3.
