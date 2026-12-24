# ADR-030: The consent ledger: captures, records by purpose, and one-time codes as evidence

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.8 (`consent_record`); adds `capture` and `mobile_check`. Builds on ADR-019 and ADR-014
- **Changed by:** ADR-132, which names the parent or guardian who consents for a child

## Context

Guide §22.8 gives `consent` a `consent_record` table: patient, purpose, notice version, channel,
the times consent was given and withdrawn, and evidence. Iteration 1a.2 (guide §19) captures
consent at the desk, on the patient's phone by QR code, or on the web, with an OTP check of the
mobile number and a receipt. DPDP needs consent for each specific purpose, tied to the notice the
patient was shown, and withdrawal as easy as consent (plan §4.2). ADR-019 asks for a consent
format that sharing with doctors and the super app can build on later, because the format is
expensive to change.

A single table with all of this on each row would repeat the notice version, the channel and the
evidence once per purpose. It also couldn't show what the patient declined, since a declined
purpose has no record.

## Decision

- **Captures.** `consent.capture` records one occasion on which a patient read the notice and
  chose: the exact notice version and the language shown, the channel (`desk`, `qr`, `web`), the
  time, the member of staff who helped (none for self-service), and the evidence. A capture is
  never changed.
- **Records by purpose.** Each purpose the patient ticks becomes a `consent.consent_record` row,
  open from the capture until it ends. At most one record per patient and purpose is open, and
  `Consents.has(patient, purpose)` asks whether one is. A purpose the patient leaves unticked is
  declined; it needs no row, because the capture's notice version lists every purpose offered.
- **Asking again.** A later capture ends each open record for a purpose it offers: `superseded`
  when the patient ticks it again (a new record opens), `withdrawn` when they leave it unticked.
  A record ends once, and nothing else in it changes. Withdrawal without a new capture (1a.3) ends
  a record the same way, as `withdrawn`.
- **Evidence.** A six-digit code goes by SMS or WhatsApp, from the lab's own sender (ADR-014), only
  to a mobile number on the patient's record. Entering it back vouches for the capture, which
  cites the code's `consent.mobile_check`, so each code backs one capture. The check keeps the
  number, whose number it is, and a SHA-256 of the check's ID with the code, never the code. Codes
  last ten minutes, five wrong tries need a new code, and a patient gets at most five codes an
  hour. A wrong try counts even though the request fails, so the code is checked in a transaction
  of its own before the capture's.
- **Events.** A capture publishes `ConsentGiven` for the purposes ticked and `ConsentWithdrawn` for
  open consents it ended, with IDs and purpose codes only (guide §5.4).
- **Messages.** Codes and receipts go through the `integration` module's `Messaging` port, queued
  in the use case's transaction and sent after it commits (guide §12.1). A code's values are
  erased from the outbox once sent.
- **Sharing later.** Consent artefacts for doctors and the super app (ADR-019) will be records whose
  purpose is a sharing purpose, with a scope: the recipient, the data types and the date range,
  and an expiry. They will end the same way, with `expired` added. This ADR adds no artefact
  columns before they are used.

## Consequences

- The evidence for each consent is one join away: record → capture → notice version and code.
- What a patient declined is derived from the notice version, so a notice's purposes must never
  change after publication, which REQ-CONS-001 and REQ-CONS-002 already enforce.
- A patient with no mobile number on their record can't consent this way. Counsel should say
  whether a signed paper form, scanned and attached, is acceptable evidence for them (open
  question).
- The code and receipt texts in `integration/message-templates.yaml` must be registered by each
  lab on DLT and WhatsApp before go-live (guide §12.3, §17).
