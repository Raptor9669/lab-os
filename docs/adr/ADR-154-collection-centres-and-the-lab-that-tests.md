# ADR-154: Collection centres and the lab that tests their samples

- **Status:** Proposed, and not built. The owner decides whether the first customers need point 2 before Phase 2; a
  pathologist and the lab's NABL adviser confirm points 3 and 4.
- **Date:** 2026-12-23
- **Changes:** nothing until it is accepted. Then: ADR-041 (a sample is tested at its visit's site), ADR-043 (whose
  analyzers are told of it), ADR-046 (whose details a report prints), ADR-084 (whose accreditation it claims) and
  ADR-111 (sending a sample)

## Context

A visit, its samples, its test results and its report all carry one site, the one the visit was made at. Each check
of who may do what goes by it, and so do the worklist, the analyzers told of a sample, quality control, the NABL symbol and
the signatory. So a collection centre set up as a site of its own can register, bill and collect, but the lab that
tests for it sees none of its samples: they are accepted, measured and signed only by staff of the centre.

The plan has the first customers send samples from a few centres to one lab (plan §2), and puts manifests, routing
and transfers between labs in `logistics`, in Phases 2 and 3 (plan §8).

## Decision

1. **Until this is built, a centre and its lab are one site.** The centre's staff are given their roles at the lab's site:
   they register, bill, collect and send, and the bench receives, with the time and temperature checked (ADR-111).
   Bills are then numbered in the lab's series and carry the lab's address, and a day is closed by each person, not by
   each centre.
2. **A site says which site tests for it**, itself unless the lab admin names another. A visit keeps both: where it was made,
   and where it is tested as set that day. Registering, billing, collecting and giving the report go by the first; receipt,
   the bench, analyzers, quality control and signing go by the second.
3. **The report is the testing site's**: its registration, accreditation and signatories. It names the centre as where the
   sample was collected.
4. **Rules that vary by state follow the site whose act they are about**: the bill the centre's, the report the testing site's.
5. **One testing site for a visit.** Sending single tests on to another lab stays a send-out (ADR-066). Manifests, riders
   and cold-box readings stay in `logistics`.

## Consequences

- Point 1 suits a lab whose centres share its registration and GSTIN. A centre that must bill in its own name or series can't use
  Lab OS that way until point 2 is built, and sales should say so.
- Point 2 adds a column to the visit, the sample, the test result and the report, and changes which site each permission
  is checked at in `specimen`, `instruments`, `results`, `quality` and `reporting`. It is a feature with its own requirements
  and tests, not a correction.
- Existing rows are tested where they were made, so nothing is rewritten.

## Alternatives considered

- **Move the sample to the lab's site when it is sent.** The visit and the report would stay at the centre, so its
  signatories and accreditation would apply to work done elsewhere.
- **Give the lab's staff roles at every centre.** They would then see the samples, but the analyzers wouldn't be told of
  them, quality control wouldn't be looked for, and the report would claim the centre's accreditation.
