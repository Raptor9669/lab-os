# ADR-147: What the bench keeps and sees

- **Status:** Proposed. A pathologist confirms points 1 and 2.
- **Date:** 2026-12-23
- **Changes:** ADR-044 (worklist), ADR-064 (storage and disposal), ADR-085 (LIS verification), ADR-102 (rejected samples)

## Context

The operations audit of 23 December 2026 found that a stored sample couldn't be rejected, that one could be disposed of while
still needed, that a long worklist was cut without saying so, and that LIS verification misread counts printed in lakhs.

## Decision

1. **A sample still needed isn't disposed of.** It is kept while a test on it is unfinished, a critical alert on it is open, or a
   report from it is unsigned, and the screen says which.
2. **A stored sample can be rejected.** It keeps its place in storage until it is disposed of.
3. **The worklist is read by department, and a cut list says that more wait.**
4. **LIS verification reads a printed value in the unit it is printed in**, such as lakhs.

## Consequences

- Every other list that stops at a limit now says so too, in the staff web and the ops console.
