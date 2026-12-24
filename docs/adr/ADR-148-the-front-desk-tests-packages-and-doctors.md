# ADR-148: The front desk: retired tests, preparation, shared package tests and doctors' details

- **Status:** Proposed. The owner decides point 3.
- **Date:** 2026-12-23
- **Changes:** ADR-037 (a test can be retired), ADR-039 (what booking and the visit show), ADR-052 (packages may share a test),
  ADR-057 (a doctor's details can be corrected)

## Context

The operations audit of 23 December 2026 found everyday front-desk work the system refused or left unsaid.

## Decision

1. **A lab retires a test and can bring it back.** It can't be ordered or priced, nor can a package it is in. QC, accreditation,
   analyzer mappings, range corrections and imported history still know it.
2. **Preparation and collection timing show at booking and on the visit, and print on the patient's slip.**
3. **Two packages may share a test.** It is done once, under the first, and each package is charged in full. A package whose every
   test is in earlier ones is refused.
4. **Whoever may add a doctor may correct their details.** Visits already made keep the name they had, and search still
   finds the doctor by it.
5. **A phlebotomist sees prices, and finds, adds and corrects doctors**, to make a visit on a round.
6. **A name may hold one slash**, as in "B/O" for a newborn.
7. **Booking warns when the patient already has a visit today.**

## Consequences

- A slip gives general advice to take medicines as usual; the pathologist confirms that wording.
