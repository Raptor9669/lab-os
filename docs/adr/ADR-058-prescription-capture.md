# ADR-058: Prescription capture

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.11 (what `prescription_image` holds). Builds on ADR-039
  (visits) and ADR-048 (write-once files)

## Context

Plan §3.1 has the desk take a photo of the doctor's slip at registration. Plan §4.7 keeps
requisitions and prescriptions as long as the report, as the evidence behind it. Guide §22.11 has
`orders` own `prescription_image`. ADR-048 gives every module write-once files: S3 under Object Lock
in production, and folders that are never overwritten in development.

A file a browser uploads may claim any type. A page that shows it back from the lab's own origin
must not let it run as a page.

## Decision

**A visit's prescriptions.** Those who make visits (`orders.prescription.attach`: the front desk,
the phlebotomist and the lab admin) attach up to 5 files to a visit at a site where they work: a
photo (JPEG or PNG) or a PDF, each at most 10 MB. A request over 12 MB is refused before it is read. A file's type comes from its first bytes, never
from what the browser says; anything else is refused. Attaching the same bytes to the same visit
again returns the file already attached.

**Kept unchanged.** Each file goes to write-once storage as `prescriptions/<visit>-<id>.<ext>`, kept
for the report's fixed period from when it was attached, since the schedule keeps prescriptions as
long as the report. The record keeps its type, size, SHA-256, and who attached it and when. Nothing
deletes or replaces one.

**Seen by those who see the visit.** Anyone who sees the visit (`orders.visit.view`) sees its
prescriptions and opens each one. The file comes back inline with the type its bytes showed,
`nosniff` and `no-store`. A photo also comes with a content security policy of `sandbox;
default-src 'none'`, so it can only be shown. A PDF opens in the browser's own viewer, which a
sandbox would refuse, and which runs nothing on the lab's pages.

**Audit.** `orders.prescription.attached` and `orders.prescription.viewed`, naming the visit.

## Consequences

- The slip behind a visit's tests is there when the technologist or the signatory needs it.
- Photos are kept as taken. The desk takes them, so any place in them is the lab's.
- When a report is signed long after its visit, the retention engine will lengthen a prescription's
  lock to match it: Object Lock allows a longer retention, never a shorter one.

## Alternatives considered

- **Keeping the files in the database.** Rejected: write-once storage is where the lab's evidence is
  kept (ADR-048), and the database would carry megabytes a visit.
- **Shrinking photos in the browser first.** Not now: the server would still check every file, and
  10 MB covers a phone's photo.
