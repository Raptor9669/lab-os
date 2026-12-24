# ADR-076: Interim reports

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.2 (the general template is at version 8) and §22.17 (a
  report's interim version, and a version's interim marks). Builds on ADR-046, ADR-047, ADR-048 and
  ADR-073
- **Changed by:** ADR-141, which allows an interim while a report is being amended; ADR-142, which lists an interim
  that reached no one

## Context

Plan §3.5 asks for "interim and final reports, for example a culture's preliminary report and the
final one with antibiotic sensitivity." Until now a report could be signed only once every test of
its visit was validated, so a slow test held back the rest.

## Decision

**Signing an interim.** A signatory may sign a draft report with at least one validated test as an
interim report, by asking for it: `interim` on the sign batch, with that report alone. The
signatory engine (ADR-047) applies as for a full report, except that it asks for a draft with a
validated test instead of a ready report; the signatory must still cover the department of every
test on the visit, those to come included. A report being amended is never signed as an interim.

**What it says.** The interim prints "Interim report", says a final report follows, and lists the
tests to follow. Its version is marked interim. Only signing renders a draft as anything but a
preview, so the model needs no flag of its own: a signed draft is an interim.

**After it.** The report stays a draft, following its results, and records the interim version it
follows. It is signed again, as another interim or, once every test is validated, in full. The next
version follows the interim, supersedes it, and says "This report completes and replaces the
interim report, version N". The report is authorised once a full version is signed.

**Delivery.** An interim goes out like any signed version: on its own if the lab sends reports that
way, or by the desk. The final goes to everyone who had the interim, as an amended version does
(ADR-073), with the usual "report ready" message: no new message template is needed. The patient's
link opens the version in force.

**Amending an interim.** A signatory may amend a report that follows an interim. The amendment
replaces the interim, and its next version carries the reason (ADR-073). That version is signed
once every test is validated, as no interim is signed while a report is amended.

**Traceability.** The model leaves the interim marks out of its JSON when they don't apply, so other
reports hash as before and the golden baselines are unchanged. The database checks that a first
version neither amends nor follows an interim, and that every later version does one or the other.

## Consequences

- A slow test, such as a culture, no longer holds back the tests already validated.
- A patient may get two messages for one visit: the interim, then the final.
- The final is signed by a signatory after the last test is validated, as any report is.
- A wrong value on an interim is corrected by amending it. The corrected version then waits for every
  test, which keeps the rules simple at the cost of the patient waiting for the correction.

## Alternatives considered

- **Splitting the visit into one report per department.** It would change what a report is and how
  it is numbered, delivered and billed, for a need that a version solves.
- **Signing interims automatically whenever a test is validated.** Signing is a signatory's decision
  (plan §11), never the system's.
