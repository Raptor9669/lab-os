# ADR-090: The dead-letter list is the messages that failed for good

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §12.1 (the dead-letter list), §22.5 (what `integration` owns).
  Builds on ADR-035 and ADR-050

## Context

Guide §12.1 sends an outbound call whose retries run out to a dead-letter list in the ops console,
and §22.5 gives `integration` a `dead_letter` table for it. Today the only outbound calls that
retry are messages, and each is already a row of `outbound_message` that ends as `failed`, with its
attempts, the kind of its last failure and when it failed. Inbound webhooks are kept in
`webhook_inbox` and processed from there. A second table would copy those rows and could drift
from them.

## Decision

The dead-letter list is the lab's `outbound_message` rows whose status is `failed`, read through an
index made for it. The ops console shows each lab's latest 100, with channel, template, attempts,
the kind of the last failure and the times; never the recipient or the values, so our team sees
them outside a support session (ADR-089). The list is read-only: a message is not sent again from
the console, because it is a patient's message, and the module that queued it (reporting, for a
report's delivery) has its own way to send again. No `dead_letter` table is created.

A future outbound call that retries and is not a message records its own end state the same way,
in its own table, and joins the list then.

## Consequences

- Our team finds a failing provider or template from the list; the staff web keeps resending.
- Nothing new to retain or erase: the rows follow `outbound_message`'s retention.
- Guide §22.5 no longer lists `dead_letter`.
