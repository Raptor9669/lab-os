# ADR-140: Changing a patient's mobile numbers

- **Status:** Proposed
- **Date:** 2026-12-23
- **Changes:** ADR-050 and ADR-081 (which links stay open), ADR-031 and ADR-032 (the patient's consent and privacy page
  links), ADR-103 (what a correction may change) and implementation guide §22.7. Requirement REQ-IDEN-017

## Context

A patient's mobile numbers were written once, at registration (`operations-audit.md`, O2). Reports go to them on their
own, so one wrong digit sent a patient's reports to a stranger every time. The link's check doesn't always help: when
the record has only an age, the link opens with a code sent to that same number.

## Decision

1. **The desk changes the numbers as a list, with a reason**, holding the permission that corrects names
   (`identity.patient.correct`). The record keeps the numbers it had before each change; one
   taken off is marked, not deleted, and is no longer read, searched or sent to. The change is refused if the
   record changed since it was read, so one clerk can't undo another's.
2. **What was sent to a removed number stops opening.** Identity says only that a contact was removed and by whom, never
   the number. Reporting withdraws the patient's report links whose number or address is no longer on the record.
3. **All the patient's privacy page links and any open consent invitation close too.** A privacy page link doesn't say
   where it was sent, and whoever holds it could read and withdraw the patient's consent. The next message carries a new
   one.
4. **An email address that is replaced or taken away is treated the same.** It still needs no reason (ADR-081).
5. **Nothing is sent again on its own.** The desk sends the report to the right number, because only the desk knows
   whether the patient already has it.

## Consequences

- A patient who only changed their number loses the old links on their phone. The screen says so before saving.
- What the wrong person already opened can't be taken back. If a report reached a stranger, the lab's privacy officer
  decides whether to record it as a breach.
- The critical-value call list and the recollection message read the record when they are used, so they follow the change.
