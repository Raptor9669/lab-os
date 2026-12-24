# ADR-092: The downtime kit and back-entry

- **Status:** Proposed
- **Date:** 2026-12-23
- **Changes:** implementation guide §22.11 (what `orders` owns), §22.13 (`specimen`'s downtime
  blocks and back-entry), §11.4 (unknown samples attach on back-entry). Builds on ADR-041 (sample IDs),
  ADR-042 (labels), ADR-044 (the unmatched queue)
- **Changed by:** ADR-144, under which values can return to the unmatched queue

## Context

ISO 15189 asks for a downtime procedure, and plan §3.9 promises one: rolls of pre-printed,
unassigned labels and paper forms for the desk, and a back-entry mode that enters the paper work
later with its real times, flagged for review (plan §6.4). Lab Connect already buffers analyzer
results and print jobs through an outage; results for sample IDs the cloud doesn't know wait in
the unmatched queue, and guide §11.4 says they attach once back-entry registers the sample ID.

Guide §6.2 names the columns: a clinical step stores when it happened and when it was entered,
with an `entry_mode` of `live`, `back_entry`, `device` or `migrated`.

## Decision

**Downtime blocks.** The lab admin reserves a downtime block of 50 to 1,000 sample IDs for a site
(`specimen.downtime.manage`). It is cut from the lab's serials like any block, so it never collides
with one, and labelling a visit never draws from it. The admin prints a block's labels, or a run of
them, on a label printer at its site through Lab Connect: each label has the sample ID's barcode,
the site's code and the word DOWNTIME, and room to write the patient's name. The downtime page
also prints the paper form the desk fills in: the patient, their mobile, the tests, the paper bill
number, the label stuck on each tube, the times of collection and receipt, and who collected it.

**Back-entering a visit.** Staff who may back-enter (`orders.visit.back-enter`: the front desk and
the lab admin) register the visit as any other, marked as back-entry with when it really happened,
at most 7 days ago and not in the future, and the paper form's bill number as its paper reference.
A number is entered once at a site: a second visit with it is refused, so a form entered twice
doesn't become two visits (REQ-ORDR-017).
The visit takes today's number, today's prices and the bill that any visit gets: what the patient
paid on paper is collected against it as usual. Whether the pre-printed paper bills stand as the tax
invoices, and how the two numbers are kept side by side, is for the lab's CA to confirm.

**Back-entering samples.** For a back-entered visit, instead of making labels, staff enter each
tube the visit needs with the pre-printed sample ID stuck on it and its real times of collection
and receipt, and who collected it (`specimen.sample.back-enter`). Each sample ID must be valid, from a downtime block of
the visit's site, and unused; the times must run from the visit's real time to collection, to
receipt, to now. The collector is chosen from the staff who collect at the site
(`specimen.sample.collect`), or "not listed" when the form doesn't say or the person no longer does;
the sample then has no collector, rather than whoever typed it in. The samples are recorded as
received with those times, entry mode `back_entry`, and when they were entered; the audit says by
whom. The bench accepts them as any sample. Labelling, collection
and receipt publish their events as usual.

**Unknown results attach.** When a sample is accepted, results the analyzers sent for its sample ID
during the outage, waiting as unmatched, are matched again exactly as the import would match them,
as the system. A result that still doesn't match stays in the queue.

**Review.** Every back-entered visit waits for the lab admin's review
(`orders.back-entry.review`), who checks it against the paper form and marks it reviewed, with a
note if they like. Back-entry and review are audited.

## Consequences

- Turnaround and the analytics count back-entered samples from their real times.
- The 7-day window is ours; a longer outage is entered as new visits.
- Manual results entered after an outage are recorded when they are entered; the analyzers' own
  results keep their times.
- The paper series for bills needs the CA's view before go-live.
