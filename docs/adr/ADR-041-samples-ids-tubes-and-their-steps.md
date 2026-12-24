# ADR-041: Samples: sample IDs from site blocks, a visit's tubes, and collection to acceptance

- **Status:** Proposed
- **Date:** 2026-12-15
- **Changes:** implementation guide §22.13 (what `specimen` owns in iteration 1.2), §22.1
  (`specimen` may also depend on `identity`), §22.9 (catalog's `Tube` and `Tests.tubes`) and
  §22.11 (orders' `OrderItems`, and more of a visit in `Visits`). Builds on ADR-010 (sample IDs)
  and ADR-039 (visits)
- **Changed by:** ADR-130, which gives samples taken at different times IDs of their own; ADR-142, which lists samples
  by the step they wait for

## Context

Iteration 1.2 (guide §20.1) needs "`specimen`: sample IDs from site blocks, labels printed through
Lab Connect, collection and acceptance". Guide §6.4 makes the sample ID 10 digits in Code 128: 9
from the site's block plus a check digit, from blocks the cloud reserves for each site, with a
separate downtime block for pre-printed labels (plan §3.9). The maximum length and the barcode
types are still to be confirmed with the pilot's analyzers. Guide §22.13 has `specimen` own the
blocks, the specimens (sample ID, visit, tube type, the tests it carries, status and times),
rejections, storage and aliquots, with the status Labelled → Collected → In transit → Received →
Accepted or Rejected → Stored → Disposed. Plan §3.3 prints one label per tube, grouped by tube
type in the CLSI GP41 order of draw.

Labels are rendered in the cloud and printed by Lab Connect (guide §10.7, §11.7). The `connect`
module isn't built yet: the Lab Connect spike of iteration 0.5 never ran.

## Decision

**Sample IDs.** A sample ID is 10 digits: a serial number of 9 digits, then a check digit by the
Damm algorithm. Each lab's serials run from 1 to 999,999,999. A site draws its samples' serials
in order from its *block*: 10,000 serials by default (`labos.specimen.block-size`), taken from the
lab's next free serial when the site needs one. Blocks never overlap, a site's block is used up
before its next one is taken, and the database refuses a second sample with the same ID in a lab,
so an ID is never reused. Downtime blocks for pre-printed labels come with the downtime kit
(guide §20.2, November) and take their serials from the same range, so they never collide.

Damm's check digit catches every mistyped digit and every swap of two neighbouring digits, which
the more familiar Luhn digit doesn't (it misses 09 for 90). It matters only for an ID typed by
hand: Code 128 has its own check for scanners. Staff who type or scan a sample ID with a wrong
check digit are told so, rather than told there's no such sample.

**A visit's tubes.** Making a visit's labels draws its samples at once: one for each tube type of
its tests, from each test version's tube, in the CLSI GP41 order of draw (citrate, serum, heparin,
EDTA, fluoride), then a urine and a stool container. A test whose tube is *other* gets a sample of
its own, since its containers vary. Each sample carries its tests. A visit's labels are made once;
add-on tests and recollection add samples later, in August. The catalogue's `Tube` becomes
catalog's public type, and `Tests.tubes` gives each test version's tube.

**Labels.** Labels print through Lab Connect, with the `connect` module, in a decision of their
own. Until then, a sample is *Labelled* once its ID is drawn, and the visit's screen shows each
tube's sample ID, tube and tests.

**Steps.** Iteration 1.2 has the first four: Labelled → Collected → Received → Accepted.

- The front desk, the phlebotomist and the lab admin make labels and record collection; the
  technologist, the signatory and the lab admin record receipt and acceptance. Every care role
  but accounts sees samples.
- Staff work only on samples of the sites they work at, by the visit's site.
- Each step records who and when, at the time it is recorded, and a recorded time never changes:
  the database refuses it. Back-entry of the real times comes with the downtime kit.
- Steps go in order: a sample not yet collected can't be received. A step already recorded leaves
  the sample as it is, so a repeated scan or click does no harm.
- The bench receives a sample by scanning or typing its ID: a collected sample is received there
  and then, and then accepted.
- Accepting a sample moves its tests from Ordered to In process, through orders' new
  `OrderItems`, inside the same transaction (guide §22.11).
- Each step is audited, and collection, receipt and acceptance publish `SpecimenCollected`,
  `SpecimenReceived` and `SpecimenAccepted`.

In transit, receipt at another site (a hub receiving a collection centre's samples), rejection
with its coded reasons and recollection task, the stability checks at receipt (the catalogue has
no stability limits yet), storage and aliquots come in August (guide §20.2).

**The patient as the visit recorded them.** A sample keeps no copy of the patient. It reads the
visit's copy through orders, which `Visits` now gives in full: the patient's number, name, sex and
date of birth, and each item's test version. Orders gives it in identity's types, so `specimen`
may also depend on `identity`, which sits above it in guide §22.1.

**Plans.** Samples are in every LIS plan (`specimen.samples`, plan version 6).

## Consequences

- One sample ID space per lab, handed out in blocks, keeps IDs short and unique without asking the
  cloud for each one, which Lab Connect and the downtime kit will need.
- Sample IDs suit the pilot's analyzers only if they read 10 digits in Code 128, which is still
  to be confirmed. A different length or symbology changes the format before the first sample is
  labelled, never after.
- The receipt screen works with any barcode scanner that types like a keyboard.
- A walk-in sample needs two extra recorded steps, collection and receipt, which give the
  transport and lab turnaround clocks their start (plan §3.2).
