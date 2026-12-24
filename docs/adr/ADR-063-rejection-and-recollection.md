# ADR-063: Rejection and recollection

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.13 (what `specimen` owns: `rejection`, and the status
  Rejected). Builds on ADR-041 (samples and their steps) and ADR-042 (labels)
- **Changed by:** ADR-102, which lets the bench reject an accepted sample too, while its tests are still at the bench;
  ADR-145, under which a sample can be rejected as lost before receipt

## Context

August's first item (guide §20.2) is "rejection and recollection". Plan §3.3 says: "Acceptance or
rejection uses coded reasons: unlabelled or mislabelled, haemolysed, clotted, too little sample,
wrong tube, leaked, or past its stability limit. A rejection creates a recollection task, notifies
the patient or centre, and counts as a quality indicator." Guide §22.13 has `specimen` own
`rejection` (the coded reason and the recollection task), publish `SpecimenRejected`, and hold
that "every rejection has a coded reason and creates a recollection task, and rejections count as
a quality indicator". The status runs "Received → Accepted or Rejected".

ADR-041 stops at acceptance: a received sample can only be accepted, and a visit's labels are made
once, with recollection to add samples later.

## Decision

**Rejecting.** The bench, who accept samples, reject them instead: only a received sample, never
an accepted one, so a sample's tests are never started and then dropped. A rejection has one of
plan §3.3's reasons (`label`, `haemolysed`, `clotted`, `insufficient`, `wrong-tube`, `leaked`,
`past-stability`) and an optional note of at most 500 characters. The sample becomes *Rejected*,
which it stays: it is never accepted after. Its tests stay Ordered, waiting for their recollected
sample. Rejecting a sample already rejected leaves it as it is. Each rejection is audited and
publishes `SpecimenRejected`. The catalogue has no stability limits yet (ADR-041), so
`past-stability` is the bench's judgement until it does.

**The recollection task.** Every rejection opens a task, kept with it in `specimen.rejection`. It
is closed in one of two ways, by those who make labels:

- *Recollected*: a new sample is labelled for the same visit and site, with the next sample ID of
  the site's block, the same tube and the same tests, and the next place among the visit's
  samples. It goes through its steps like any other, and its label prints as any other does
  (ADR-042). Recollecting again returns the same new sample.
- *Closed* without one, with a note of why, such as when the patient won't come back. Cancelling
  or refunding the tests then goes the usual way (ADR-055).

A task, once recollected or closed, stays so. The desk sees the open tasks at their sites, oldest
first, with the patient and visit, so they can call the patient back.

**Telling the patient.** Until text messages come in October (guide §20.2), the open-task list is
how the desk is told: they call the patient. The message the lab sends then needs a template of
its own, which every lab registers as their DLT template, and a decision of its own.

**The quality indicator.** For a period of days, the samples received at the staff member's sites,
the rejections among them, and the rejections by reason. A rejection counts in the period of the
day it was received, in India's time, so the rate is of the samples received then. Dashboards
come with basic MIS in October.

**Who sees what.** As for every sample: staff work only with rejections of the sites they work at,
by the sample's site.

## Consequences

- The status gains Rejected. In transit, stored and disposed come with storage, later in August.
- A visit's tests may be carried by more than one sample, a rejected one and its recollection; the
  modules that test samples hear only of the accepted one (`SpecimenAccepted`).
- The rejection rate is countable from day one of the pilot.
