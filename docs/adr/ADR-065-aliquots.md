# ADR-065: Aliquots

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.13 (what `specimen` owns: an aliquot is a `specimen` that
  names the sample it was poured from, so it needs no table of its own; the event
  `SpecimenAliquoted`). Builds on ADR-041, ADR-043 and ADR-064
- **Changed by:** ADR-145, under which aliquots carry the remarks on their sample

## Context

Guide §20.2 has August build "aliquots", and plan §4.5 lists aliquots among `specimen`'s work. A
lab pours part of a sample into a second tube when some of its tests run on another bench or
analyzer, or go to a reference lab (the send-outs that follow), so that the first tube is not
held up or opened twice. Each tube must still carry its own barcode and identifiers (plan §3.3),
and an analyzer that reads the second tube's barcode must be told which tests to run on it
(guide §11.4).

## Decision

**What an aliquot is.** The bench pours an aliquot from an accepted sample of its sites, for one
or more of the tests that sample carries. The aliquot is a sample in its own right: the site's
next sample ID, the same visit, site and tube type, and the visit's next place. Its label prints
as it is poured, on the label printer at the site the bench names (ADR-042); staff who make labels
reprint it with the visit's others. The tests chosen move to it: from then on, the aliquot carries
them and its first sample does not. A sample may give several aliquots, and an aliquot may give
its own, but only while it is accepted: once it is stored, it has been tested (ADR-064).

**Its steps.** An aliquot is accepted as it is poured, by the staff member who pours it. It keeps
its first sample's collection and receipt, since its blood was drawn and received then, and
stability and turnaround time count from them. Its label is made later than that collection, so
the database's rule that each step follows the one before allows that one exception, for
aliquots only. The aliquot and its first sample each name the other in their views.

**Its tests follow it.** Specimen publishes `SpecimenAliquoted` with the aliquot, its first sample
and the tests that moved. Results moves those tests' results to the aliquot's sample ID, and
instruments moves them in the analyzers' order cache: the aliquot's barcode gets an entry for
them, and the first sample's entry is sent again without them. A moved result names the time the
aliquot was accepted, since that is when its tube was, while the report shows when the lab
received the sample, which the aliquot keeps. Events arrive at least once and in no fixed
order, so both listeners keep one rule: a test belongs to the latest accepted of the samples that
carry it, as an aliquot is always accepted after the sample it is poured from. Whichever event
comes first, each test ends with the tube that holds it. An analyzer that
had the first sample's entry before keeps it until the entry expires: if it then sends a result
for a moved test under the first sample's ID, instruments keeps the message and marks that result
not ordered for the sample, so it reaches no test (ADR-043).

**Permission and audit.** Pouring is a bench task: `specimen.sample.aliquot` goes to the
technologist, the signatory and the lab admin. It prints the aliquot's label itself, since the
bench doesn't make a visit's labels. Each aliquot is audited as
`specimen.sample.aliquoted`, with its first sample and the tests that moved. Creating one is
idempotent on its key.

## Consequences

- A test is carried by one sample that the lab tests at a time, so a worklist, an analyzer and a
  result each name the tube that holds the test.
- Moving tests never changes a value already recorded. The lab pours aliquots before testing, as
  storage follows testing; a value recorded before the move stays, with the analyzer message it
  came from.
- Send-outs build on this: a test sent to a reference lab is usually poured into an aliquot first.
