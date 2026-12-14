# ADR-036: Patients in Comply mode: the lab's own patient IDs, and importing patients

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.7 (the patient record, the API, and what the privacy kit
  needs of identity), REQ-SAAS-004's example. Builds on ADR-008 (plans and entitlements) and
  ADR-035 (setting up a Comply lab)

## Context

Iteration 1a.5 (guide §19) puts Comply labs on Lab OS next to the LIS they keep. Guide §19 says
phase 1a builds "the parts of `identity` that consent needs", and that consent records link to
identity patients, so a Comply lab's patients carry over when it moves to the full LIS.

Until now every identity operation needed the `identity.patients` feature, which Comply leaves
out (REQ-SAAS-004). Every consent screen sits under a patient, so a Comply lab couldn't take
consent at all. Plan §5.3 puts the privacy kit (notices, consent, rights requests, breach register)
in every plan, and REQ-SAAS-005 keeps compliance features out of any plan's reach.

A Comply lab already has a patient index: its LIS. Its desk registers each patient there first,
and the LIS gives the patient an ID. Lab OS needs a record of the person to link consent to, and
the LIS's ID to find them again and to act on withdrawals and erasure in the LIS.

## Decision

**The lab's own patient ID.** A patient may carry a *lab reference*: their ID in the lab's LIS, or
in the system the lab used before Lab OS.

- A lab reference has 1 to 40 letters, digits and `/ . _ -`, and starts with a letter or a
  digit. It is kept in capitals, so `ab-12` and `AB-12` are the same reference.
- No two of a lab's patients have the same lab reference. It never changes once set.
- It may not be an Aadhaar number, as no free text may (plan §4.2).

**What every plan has.** The privacy kit needs these, so they are never behind a plan:

- opening a patient;
- finding a patient by their lab reference, exactly;
- registering a patient with a lab reference;
- importing patients from the lab's LIS as CSV.

**What `identity.patients` adds.** This is the patient index of a lab whose LIS is Lab OS, in every
LIS plan:

- registering a patient without a lab reference, so that Lab OS gives the patient their ID;
- searching by name, mobile number or patient ID;
- likely duplicates while registering.

Without the index, the LIS's ID is the key. It stops duplicates the way matching does in the full
LIS, and the desk needs no name search: it has the ID the LIS has just given.

**Importing.** A lab admin imports a CSV export from their LIS (`identity.patient.import`):

- **Columns.** The columns are `lab_reference`, `full_name` and `sex` (`female`, `male`, `other`,
  or `F`, `M`, `O`), and exactly one of `date_of_birth`, `birth_year` or `age_years`. These are
  optional: `mobile`, `mobile_relationship` (`self` if left out), `address` and `pincode`.
  Columns are found by their header, and extra ones are ignored. An age is taken as of the day of
  the import, as at the desk.
- **Checks.** Every row is checked as the registration form is. A file with an invalid row imports
  nothing, and the problem names each row (counting the header as row 1) and column that is
  wrong. A lab reference may appear once in a file.
- **Patients already in Lab OS.** A row whose lab reference is already known is left as it is, and
  counted. Importing the same export again changes nothing, so a lab can import each week's
  registrations, or everything again.
- **Size.** A file has at most 10,000 patients. A bigger export is imported in parts.
- **Records.** Each import is recorded with its counts, and each patient it adds points to it. One
  audit event records the import, and imported patients publish no `PatientRegistered`, so nothing
  treats a lab's history as people who have just registered.
- **Concurrency.** Imports and registrations take the lab's patient-number counter first, so they
  queue. A reference checked as new is still new when it is written.

## Consequences

- A Comply lab can take consent from its first day. It can do so with no import, by adding each
  patient as they register in its LIS.
- When the lab moves to an LIS plan, its patients, their consent and their lab references stay.
  Name search and matching start working on them.
- Lab OS holds for a Comply lab only what consent and rights requests need, and nothing clinical.
- The staff web shows a Comply lab a find-by-lab-reference screen in place of patient search, and
  a registration form with the lab reference required and no matching.
- Correcting an imported patient's details waits for the update use case (guide §22.7, "update").
  Until then a re-import doesn't overwrite them.

**If accepted:** update guide §22.7: add the lab reference to the patient record, and import and
find-by-lab-reference to the API. Note that the operations listed above are in every plan.
