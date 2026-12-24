# ADR-081: Reports by email

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §10.6 (a link can go by email, its code too), §12.4 (how email
  is sent), §22.5 (email through the `Messaging` port), §22.7 (a patient's email address) and
  §22.17 (an email delivery). Builds on ADR-050, ADR-073 and ADR-080
- **Changed by:** ADR-140, which withdraws links sent to an address taken
  off the record

## Context

Plan §3.5 lists email among report deliveries, and plan §5.3 includes "WhatsApp, SMS and email
delivery" on every plan. Guide §12.4 names Amazon SES in Mumbai, sending from our domain under the
lab's name. ADR-050 built the WhatsApp and SMS link with its consent per channel, and the patient
record has had no email address.

## Decision

- **The patient's address.** A patient record gains one optional email address, the patient's own,
  given at registration, in an import, or later from the delivery panel. Its domain is kept in lower
  case; a merged record keeps its address as it was (ADR-059). Giving or removing it is audited, the
  audit showing only that an address was given.
- **Consent.** Email is a purpose of its own, `report-by-email`, which a lab's notice lists and the
  patient agrees to as they do for WhatsApp or SMS. Without it, nothing goes by email.
- **What is sent.** The same link as by WhatsApp or SMS, never the PDF (plan §11), as plain UTF-8
  text with a subject in the patient's language, from our address with the lab's name as sender.
  Only templates with a subject in each of their languages go by email: the report's link, its
  amendment and the code that opens it. A non-ASCII lab name goes as RFC 2047 encoded words.
- **When it goes.** On its own once signed, beside the WhatsApp or SMS message, when the patient
  agreed to both: they asked for both. The desk can send it again by email. An amended version goes
  to an address that had the earlier one while it is still the record's and the patient still
  agrees (ADR-073). A link sent by email asks for the date of birth or, for a record with an age
  only, sends its code to the same address. The doctor's copy never goes by email (ADR-080).
- **How it is sent.** Through the `Messaging` port and its outbox, as text messages are, so it is
  queued in the use case's transaction, sent after the commit, retried and erased alike. Each
  channel has exactly one sender, so a server refuses to start until every environment names its
  email provider: SES where the server runs, with its own AWS credentials and a configuration set
  for bounces and complaints; elsewhere a fake that shows each email in the local Mailpit.

## Consequences

- A patient who prefers email gets their report there, behind the same checks, at SES's price.
- Each lab's notice needs the new purpose, which counsel approves, before patients can agree to it.
- The sending domain needs SPF, DKIM and DMARC, and SES production access, before go-live; Chain and
  Enterprise labs that send from their own domain (guide §12.4) set up DKIM during onboarding, a
  later change to the sender. Bounces and complaints recorded by SES are not yet read back into the
  delivery's status.
- SES joins the sub-processor list, with data held in Mumbai.

## Alternatives considered

- **Attaching the PDF.** Mail is forwarded and kept unencrypted for years; a link that expires and
  asks for a check keeps the report under the lab's control (plan §11).
- **SMTP to SES instead of its API.** It needs SMTP credentials of its own to keep, where the API
  uses the server's role, and reports failures less precisely.
- **A port of its own for email.** It would repeat the outbox, retries and erasure the `Messaging`
  port already has.
