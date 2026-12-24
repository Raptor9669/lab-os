# ADR-082: Printing reports through Lab Connect

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §11.3 (a print job may be a document), §11.7 (report printers)
  and §22.6 (the `Printing` port prints documents). Builds on ADR-042, ADR-072, ADR-077 and ADR-079
- **Changed by:** ADR-142, which lists a doctor still to be given a report

## Context

Guide §11.7: "For reports, the cloud sends the PDF and the agent prints it with PDFBox, on the
chosen printer and tray." Guide §20.2 puts printing through Lab Connect in October. Today the desk
opens the signed PDF, or the copy for letterhead, in the browser and prints it from there: a dialog
for every report, on whichever printer the browser chooses, with the PDF left in the PC's downloads.

## Decision

**Report printers.** The lab admin adds a report printer to a Lab Connect device as they add a label
printer, but by the name of a print queue on the device's PC, and optionally the tray to take paper
from. Printers are installed for the whole machine, so the agent's service sees them (guide §11.7).
A printer is either a label printer or a report printer; the label printing screens offer only
label printers, and the report screen only report printers.

**The message.** A report job goes to the agent as a new message type, `print.document`: the queue,
the tray, the number of copies and the PDF. The agent prints it with PDFBox through the operating
system's print service, and acknowledges it as a label job is: printed, or failed with the reason,
such as no printer of that name on the PC. Adding a type changes no existing message, so protocol
version 1 stays: an agent from before this change refuses the type with an acknowledgement, and the
job shows it failed and why. Every message stays under the channel's 1 MiB, so a PDF over 760,000
bytes is refused before it is queued (`CONNECT_DOCUMENT_TOO_LARGE`); a signed report is about 90 kB.

**Printing a report.** Staff who send reports print a signed version from the report's screen, on a
report printer at the report's site, in one to five copies: on plain paper as it was signed, or on
the lab's pre-printed letterhead as its copy for letterhead (ADR-077). Only the report's latest
version prints; a report held for dues doesn't (ADR-072), as its link can't be sent. A report with a
sensitive test prints only for staff who may see sensitive results, and printing it is audited as a
view (ADR-079). Every print is audited with its version, printer, job and copies. The job's PDF is
cleared once the job is done with, as label commands are.

## Consequences

- The desk prints a report with one click, on the printer meant for reports, with no file left on
  the PC.
- The screen shows whether the job printed, or why not, as label printing does.
- A PC needs a Lab Connect agent to print reports this way; opening the PDF in the browser remains.
- Agents have to be updated before their labs print reports through them.

## Alternatives considered

- **Raw PDF to port 9100.** Many office printers take PDF there, but not all, and no tray could be
  chosen.
- **Protocol version 2.** No existing message changes, and an older agent already answers an unknown
  type with a clear refusal.
- **Splitting a large PDF over several messages.** Reports are far under the limit; a chunked
  transfer can come when one isn't.
