# ADR-087: The message that asks a patient back for a new sample

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §22.1 (`specimen` may depend on `integration` and `consent`)
  and §22.13 (what `specimen` offers). Builds on ADR-063 and ADR-081

## Context

ADR-063 opens a recollection task for each rejected sample and leaves telling the patient to the
desk's phone until text messages arrive, with the message to get a decision of its own. SMS and
WhatsApp delivery now exist (guide §12), and every lab registers each template's exact text with
DLT and WhatsApp.

## Decision

**The desk sends it, from the task.** Staff who settle recollection tasks
(`specimen.label.create`) send the patient one message from an open task, when they choose to:
some patients are still at the lab, or are better called. It is never automatic. A task takes one
message; after that the desk calls.

**To whom, and how.** To the patient's own mobile number on their record, or the first one when
none is their own. By WhatsApp when the patient agreed to reports by WhatsApp, otherwise by SMS when
they agreed to reports and updates by SMS; with neither, it isn't sent and the desk calls. It goes
in the language the patient read the notice in.

**What it says.** The template `specimen.recollection-needed`: the lab's name, the day the sample
was collected, the site to come to, and the link to the patient's privacy page that every message
about their care carries (ADR-032). It names no test and no reason, so it never discloses a
sensitive test (ADR-079) to whoever reads the phone.

**Records.** The task keeps the channel, the message, when it was sent and by whom; the send is
audited as `specimen.recollection.messaged`.

## Consequences

- `specimen` depends on `integration` for messages and on `consent` for the patient's choices, both
  above it in guide §22.1.
- Labs register one more DLT and WhatsApp template, with its Hindi text reviewed.
- Counsel should confirm that the notice's "reports and updates" purposes cover this message.
