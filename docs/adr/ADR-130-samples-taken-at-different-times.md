# ADR-130: Samples taken at different times

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-041, implementation guide §22.9, §22.13. Requirements REQ-CATL-018,
  REQ-SPEC-020

## Context

ADR-041 puts all of a visit's tests in the same tube type into one tube. Fasting glucose and glucose two hours after a
meal are both taken in fluoride, so they got one label, and one of the two results was wrong.

## Decision

1. **A test's version may say when its sample is taken:** fasting, before the next dose, or some minutes after a meal or a
   dose. Most tests say nothing.
2. **One tube for each tube type and each time.** Labels are planned in the order the times come, and each names its own.
3. **A test at any time shares the first tube of its type,** so nobody is pricked twice for it.
4. **The time stays with the sample.** A recollection asks for the same time, a divided sample keeps it, and a test is
   added to a sample already taken only when the times agree.
5. **It is a plan, not a proof.** Lab OS prints and shows when to take a sample. The time it was really taken is what the
   phlebotomist scans, and both go on the report (ADR-131).

## Consequences

- Labs set the time on their timed tests in a new version, which the pathologist approves. Until then those tests still
  share a tube: a lab that offers them does this before go-live.
- Two or more draws of a tolerance test are separate tests, each with its own time.
- **For the pathologist to approve:** the times each test names, and sharing the first tube.

## Alternatives considered

- **Naming the time on the order at the desk.** Rejected: it belongs to the test, and the desk would have to remember it.
- **A tube for each test with a time.** Rejected: two fasting tests would then be two pricks.
