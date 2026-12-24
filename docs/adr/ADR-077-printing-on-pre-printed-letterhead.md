# ADR-077: Printing on pre-printed letterhead

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.2 (letterhead mode; the general template is at version 9)
  and §22.17 (`report_version_model`, letterhead margins in `report_settings`). Builds on ADR-046,
  ADR-048 and ADR-075
- **Changed by:** ADR-131, which names the patient on every page; ADR-141, which voids a signed report made by
  mistake; ADR-151, which prints a version no longer in force from a marked copy

## Context

Plan §3.5 asks for printing "with or without letterhead, for pre-printed stationery", and plan §3.8
for print layouts with "no header or footer" and adjustable margins. Many Indian labs print on
stationery with their logo and address already on it. The signed PDF carries our running header,
and a PAdES-signed PDF can't be changed (ADR-048).

## Decision

**The setting.** The lab admin gives, in the report settings, the room the lab's letterhead takes at
the top (20 to 120 mm) and bottom (15 to 60 mm) of an A4 page, or none for plain paper only.

**The copy.** Each signed version can then be printed as a copy for the letterhead: exactly what was
signed, without our running header, inside those margins. The lab's registration moves from the
header into the page, as reports must show it (plan §3.5). The page number and a line saying it was
printed from the electronically signed report sit at the top of the bottom margin, clear of the
stationery's own footer. The signatory's block and the QR code are as signed, so anyone can check
the copy against the signed version. The copy isn't signed itself; the signed PDF never changes.

**What was signed.** A copy must print what was signed, not the report as it reads today. Signing now
keeps each version's render model, as JSON, in `report_version_model`: it is made with the PDF when
the batch is prepared, kept with the batch's PDF until the batch closes, and stored with the version
when it is authorised. A version signed before this has no copy for letterhead
(`REPORTING_LETTERHEAD_COPY_UNAVAILABLE`); its signed PDF still prints.

**Not part of the signed record.** The margins don't change what a signed version prints, so they
are left out of the settings' configuration hash (ADR-075). The model's letterhead mark is left out
of its JSON when false, so signed reports hash as before. Reading a copy is a read like the signed
PDF's: it needs `reporting.report.view` at the report's site.

## Consequences

- Labs with pre-printed stationery use it without a second system.
- Each version keeps its model, a few kilobytes of patient data held as long as the version.
- The template also serves the copy, so its version went up to 9 although signed reports print as
  before.
- Guide §10.3 has the golden fixtures cover letterhead mode. Its baseline needs a person's approval
  (ADR-029), so the copy is tested by its text until one is approved.

## Alternatives considered

- **Signing a second PDF without the header.** Every signing would render twice, slowing batch
  signing, for a copy most reports never need.
- **Rendering the copy from the report as it reads now.** It would print details changed after
  signing, such as a corrected name, which the signed version doesn't carry.
