# ADR-117: Technologist registration and training hours

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-047, whose registry this adds to; implementation guide §22.3.
  Requirements REQ-PLAT-029 and REQ-PLAT-030

## Context

Plan §4.3: under the NCAHP Act, 2021, laboratory technologists must register once registration opens. A
registration lasts 5 years and needs 15 hours of continuing professional development (CPD) a year. The
lab keeps each technologist's number, expiry and hours, and is warned before expiry. The registry so
far holds only medical council registrations, and warns of nothing.

## Decision

1. **A registration of its own.** The number and its last day, beside the council registration, since
   neither replaces the other. It is recorded against the account's version, as the profile is.
2. **Training is a list of what was done.** Title, provider, day and minutes, as the certificate gives
   them. An entry is never changed: a wrong one is struck out, with a reason, and stops counting.
3. **The hours are those of the last twelve months.** The regulations' own year isn't settled until
   the boards are set up, and a rolling year never shows last year's hours as this year's.
4. **Warned from 90 days before the last day**, on the staff list and the registrations page, for
   council registrations too.
5. **It warns and never blocks.** Registration hasn't opened, so a technologist without one keeps
   working. The signatory engine goes on refusing a signatory whose council registration has ended.

## Consequences

- The 15 hours and the 90 days are one constant each in `StaffRegistrations`. The 15 hours rest on plan
  §4.3, to confirm once the boards publish their rules.
- The event `StaffRegistrationExpiring` waits for messages to staff: nothing would listen to it yet.
- Certificates themselves aren't kept: the lab files them as it does now.

## Alternatives considered

- **Only a total of hours a year.** Rejected: an inspector asks what the hours were.
- **Blocking result entry once a registration ends.** Rejected: the law doesn't ask for it yet.
