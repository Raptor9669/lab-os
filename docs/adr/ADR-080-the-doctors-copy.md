# ADR-080: The doctor's copy

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.6 (a delivery can be the doctor's copy, opened with a code
  sent to the doctor), §12.3 (three more message templates for each lab to register), §22.7 (a
  practitioner's mobile) and §22.17 (`delivery.practitioner_id`). Builds on ADR-050, ADR-057 and
  ADR-073

## Context

Plan §3.5 lists "a copy for the doctor" among report deliveries, and the desk records the referring
doctor "for the report copy only" (plan §3.1). ADR-057 indexed practitioners without a number to
reach them, and ADR-050's links open only for the patient, behind their date of birth or a code sent
to their own number. The doctor portal (plan §5.3) and results to Clinic-OS (plan §10.2) come later.

## Decision

- **The doctor's number.** A practitioner gains an optional mobile number, given when they are added
  or later from the visit's delivery panel (`identity.practitioner.register`). Changing it is audited.
- **Sent at the patient's asking.** The desk sends the doctor's copy from the visit, by WhatsApp or
  SMS, when the patient asks at the counter, much as it sends the patient's own again. It never goes
  out on its own: the lab's notice names no purpose for sharing with doctors, so the patient's asking
  is the basis, and the delivery records who sent it. Dues hold it as they hold the patient's.
- **Never a sensitive report.** A report with a sensitive test isn't sent to the doctor at all
  (`REPORTING_SENSITIVE_TO_DOCTOR`): the HIV Act's consent and counselling make its release the
  patient's own (plan §4.4). The patient can share their own link.
- **Opened by the doctor's code.** The doctor's copy is a delivery naming the practitioner, with
  `referring-doctor` as whose number it went to. Its link opens only with a code sent to that number,
  never a date of birth, and its page speaks to the doctor of their patient's report. Its message
  carries no privacy link, the patient's own page. It runs as the patient's link does, so its
  openings and downloads are audited against the delivery, which names the doctor.
- **Amendments.** An amended version goes to the doctor again (plan §3.5, ADR-073) while the visit
  still names them and the lab still has the number the earlier copy went to.
- **Templates.** `reporting.doctor-report-ready`, `reporting.doctor-report-amended` and
  `reporting.doctor-report-code` join the templates each lab registers on DLT and WhatsApp.

## Consequences

- A referring doctor gets the report the patient asked them to have, behind a code only their phone
  receives, with every opening audited.
- Each lab registers three more templates, and their Hindi texts need a reader's review.
- Sending on its own, once the patient's consent can name doctors, is a later change to the notice
  and to this decision, as are the doctor portal and electronic results to clinic systems.

## Alternatives considered

- **Sending it on its own to every referring doctor.** It would share health data with no consent
  recorded for that purpose, and could reach a doctor the patient no longer sees.
- **Letting the doctor open it with the patient's date of birth.** Doctors rarely have it to hand,
  and anyone holding the date of birth and the forwarded link could open it.
