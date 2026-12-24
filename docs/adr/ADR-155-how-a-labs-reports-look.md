# ADR-155: How a lab's reports look

- **Status:** Proposed. A pathologist looks at a sample in both typefaces, and the lab's NABL adviser confirms that the symbol
  may print on the left (point 3).
- **Date:** 2026-12-23
- **Changes:** ADR-013 (what a lab configures), ADR-046 (the general template), ADR-084 (where the symbol prints)

## Context

ADR-013 and guide §10.2 promise that a lab configures our templates without touching HTML: its logo, fonts, the layout of
the signature, the position of the NABL symbol, the footer and which optional fields show. A lab could change only how
many earlier results show, the layout by department and the room its letterhead takes, so every lab's reports
looked alike.

## Decision

1. **The report settings hold how reports look**: a logo, one of two typefaces, the side the signature prints on, the side
   the NABL symbol prints on, and one line for the foot of every page. The defaults print as before, and a report of
   a lab that changed nothing hashes as before.
2. **The logo is a PNG** of at most 256 KB and 2,000 pixels a side, known by its bytes, as the NABL symbol is. It is a
   write-once file kept as long as reports are. A report's stored model names the file and doesn't carry the image, so a
   copy of an old report prints the logo of its day even after the lab replaces it.
3. **Only the look changes.** Nothing a report must show can be turned off, moved off the page or made smaller. The NABL
   symbol prints only when the report may claim it (ADR-084), on whichever side.
4. **The typefaces are Noto Sans and Noto Serif**, which our renderer has for English and the Indian scripts. A lab
   can't upload a font: a glyph it lacks would silently print in another.
5. **There are no optional fields yet.** Every field the general template prints is asked for by ISO 15189 or by a decision, or
   is left out when it is empty. One that a lab may hide needs its own decision.
6. **A copy for letterhead leaves out the logo and the footer line**: the stationery has its own (ADR-077).
7. **The lab admin sees a sample** with the settings as saved. It has no patient, its values are words, and SAMPLE is
   across every page.

## Consequences

- The general template is at version 17. What the settings were is part of each version's configuration hash.
- A change to the look between a batch being made and its signatures coming back is a change to what is signed, so
  the batch's reports are signed afresh, as after any other change to the settings.
- The golden baselines cover the default look. A baseline of another look needs a person's approval first; until then tests
  check its logo, fonts and text.

## Alternatives considered

- **The logo inside each report's model**, as the NABL symbol is: simpler to reprint, but it would store up to 340 KB
  again with every report.
- **HTML or CSS from the lab.** Refused in ADR-013: a template nobody tested could hide a value or a flag.
