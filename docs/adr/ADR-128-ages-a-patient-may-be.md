# ADR-128: The ages a patient may be

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-104, implementation guide §22.10, §22.11 and §22.16. Requirement
  REQ-RSLT-029

## Context

Many patients give an age, not a birth date. Lab OS kept a birth date worked out from it and marked it approximate,
then chose the reference range as if it were exact. "18 years" may be 18 or almost 19, and a birth year alone may be
wrong by a year either way of the middle. For a baby whose age was given in days or months, the error was the same
size as the ranges themselves.

## Decision

1. **A birth date is kept with the first and last day it may be.** They follow from what was said: the day itself, an
   age in years, months or days on the day it was given, or a year. The visit keeps them with its copy of the patient.
2. **A range is used only when it is right for every age in between.** When all of them have the same limits, the value
   is compared as usual. When they don't, or one has no range, the value has no range and needs review (ADR-104).
3. **Critical limits are the strictest of all of them.** A value past a critical limit at any age the patient may be
   raises the alert.
4. **Staff see why.** The test's screen gives the ages the patient may be, and says that an exact birth date settles it.
   Correcting the date reads the values again (ADR-103).

## Consequences

- Most adults are unaffected: their ranges don't change within a year.
- Visits from before this decision were given the widest days their recorded precision allows.
- Reports print the age as before, from the recorded date.
- **For the pathologist to approve:** holding such a value for review, rather than choosing the nearer range.

## Alternatives considered

- **Using the middle of the possible ages.** Rejected: that is what was done, and it is a guess.
- **Asking for an exact birth date at registration.** Rejected: many patients don't know it, and the desk would invent one.
