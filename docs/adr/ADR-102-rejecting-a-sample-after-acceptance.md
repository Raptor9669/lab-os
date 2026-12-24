# ADR-102: Rejecting a sample after it was accepted

- **Status:** Proposed. It lets values already recorded be set aside, so it needs a pathologist's
  approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-20
- **Changes:** ADR-063 (a sample is rejected "only a received sample, never an accepted one");
  implementation guide §22.11, §22.13 and §22.16. Builds on ADR-041, ADR-044 and ADR-098
- **Changed by:** ADR-147, under which a stored sample can be rejected

## Context

ADR-063 let the bench reject only a received sample, so that a sample's tests were never started
and then dropped. But haemolysis, a clot or too little sample is mostly found at the analyzer or
on the centrifuge, after acceptance. The bench then had no rejection to record, no recollection
task, and a test that could only be resulted from a sample known to be bad.

## Decision

**An accepted sample is rejected as a received one is,** with the same coded reasons, by the same
staff (`specimen.sample.accept`), and opens the same recollection task. A stored or disposed
sample isn't rejected: its testing is over.

**Only while its tests are still at the bench.** Each of its tests is Ordered, In process or
Resulted (or Cancelled). A test that is sent out, validated or on a signed report refuses the
rejection: a validated test is first sent back to the bench (ADR-101), a reported one amended
(ADR-073). `orders` checks this and moves the tests back to Ordered, to wait for the recollected
sample.

**What was recorded is set aside, never deleted.** In the rejection's transaction `specimen` tells
the modules that worked on the sample, through `AcceptedSampleWork`, which `results` implements:
each unfinished test result of the sample becomes Sample rejected. It keeps its sample ID, values
and revisions, leaves the worklists, takes no more values and is never validated or reported. An
analyzer's value that arrives later for the rejected sample is ignored.

**The recollected sample starts afresh.** When it is accepted, each test gets a new test result
on the new sample: one test result of an order item is in use at a time.

**Each tube on its own.** Rejecting a sample doesn't reject its aliquots or the sample it was
poured from; the bench rejects each tube it finds bad.

## Consequences

- A rejection after acceptance is on the rejection log and in the rejection rate, as plan §3.3
  asks.
- A critical alert a set-aside value opened stays open until a call is logged: the lab still
  tells the clinician, or records why not. Whether it should close on its own is the
  pathologist's decision.
- Turnaround time for the test runs from the recollected sample's steps.

## Alternatives considered

- **Keeping the test result and clearing its values.** No value is ever overwritten or removed
  (plan §3.4); the values belong to the rejected sample and stay with it.
- **Cancelling the tests and ordering them again.** A new visit and bill for the lab's own
  recollection.
