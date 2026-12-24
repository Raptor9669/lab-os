# ADR-129: Ranges that leave someone out

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-037, ADR-104, implementation guide §22.9. Requirement REQ-CATL-017

## Context

A version could be approved with a range for women only, or from one year of age, and nobody was told. ADR-104 makes a
value with no range visible at the bench. By then the patient is waiting.

## Decision

1. **The version lists who has no range.** Each parameter with ranges is checked for every age from birth, for women and
   for men, and in each trimester when its ranges name one.
2. **The pathologist may approve it all the same, with a reason,** such as a test only done for women. The reason stays on
   the version and in the audit trail.
3. **A parameter with no ranges at all isn't a gap.** It is a choice the version shows already.
4. **A patient recorded as "other" isn't counted.** Only a range for any sex applies to them, and which one is right is
   the pathologist's to say for each patient (ADR-104).

## Consequences

- Versions approved before this keep working. Their gaps show on their page.
- The list says who is missed, not what their range should be: ranges still need a source.
- **For the pathologist to approve:** that a reason is enough, and that "other" isn't listed.

## Alternatives considered

- **Refusing to approve a version with a gap.** Rejected: some tests are rightly for some people only.
- **Warning without asking for a reason.** Rejected: nobody could later tell a choice from an oversight.
