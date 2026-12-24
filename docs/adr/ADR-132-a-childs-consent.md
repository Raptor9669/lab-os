# ADR-132: A child's consent is their parent's or guardian's

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-030, ADR-031, implementation guide §22.8. Requirement REQ-CONS-013

## Context

Labs test children every day, and the privacy choices were taken as if every patient were an adult: a code to any
number on the record confirmed them, and nothing said who had chosen. The DPDP Act §9(1) asks for the verifiable
consent of a child's parent, or of the lawful guardian of a person with a disability who has one. A child is under 18.

The government's note on the Rules says the parent's consent is needed "unless the processing relates to essential
services such as healthcare" ([PIB, 17-11-2025](https://static.pib.gov.in/WriteReadData/specificdocs/documents/2025/nov/doc20251117695301.pdf)).
As reproduced outside the gazette, Rule 12 and the Fourth Schedule exempt a clinical establishment only for health
services to the child, as far as her health needs. Whether a diagnostic lab is one, and whether reminders and message
channels are such services, is for counsel. Taking the parent's consent for every purpose is right either way.

## Decision

1. **Under 18 is the cautious reading of the record.** A patient whose birth date is approximate counts as a child
   while any date it may be makes them one (ADR-128).
2. **The code goes to the parent or guardian.** A child's choices are confirmed only by a code to a number the record
   gives as a parent's or a guardian's. With none on the record, the desk is asked to add one.
3. **They give their name.** The choices keep it, and whether the record calls them the parent or the guardian. It is
   shown on the patient's record, and the audit trail keeps only the relationship.
4. **An adult may have a guardian.** A code to a number the record gives as a guardian's confirms an adult's choices
   too, with the guardian's name. A parent's number doesn't: at 18 the choice is the patient's.
5. **The same rules hold at the desk and on the phone.** An invitation for a child is sent only to such a number.
6. **Nothing lapses on a birthday.** Once the patient is 18, their record asks for their own choices. Until they make
   them, their guardian's stand.
7. **Consent never stops care.** A child is registered and tested without these choices, as an adult is.

## Consequences

- Choices recorded for children before this stand, and the record says they name no parent or guardian.
- The relationship is what the desk recorded with the number. The code shows that the person holds the phone, not that
  they are the parent.
- **For counsel to settle before a lab uses it:** whether that is verifiable consent under Rule 10, which asks that the
  parent be an identifiable adult; what proof of appointment Rule 11 asks of a guardian; whether the exemption covers a
  lab; the words the parent agrees to; and who may ask for a child's data or its erasure.
- Not covered: consent on paper, and a parent who has no mobile number.

## Alternatives considered

- **Relying on the healthcare exemption and asking children as adults.** Rejected: it may not reach message channels or
  reminders, and counsel hasn't said it covers a lab.
- **Checking the parent through DigiLocker.** Not now: it needs an account and an agreement, and counsel may not ask for it.
- **Ending the consents at 18.** Rejected: a report channel would stop on a date nobody chose.
