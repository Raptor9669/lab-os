# ADR-011: Audit events sealed into a hash chain per tenant

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.8, §5.1, §5.3, §6.1 principle 8, §6.5; implementation guide v1.0 §2 row 6, §6.6, §16.2, §22.3

## Context

Every compliance-relevant action writes an audit event, and the audit log is append-only and hash-chained (plan §4.8, §6.1 principle 8). Hashing must never slow the front desk, and deleting one tenant must never break another's chain (guide §2 row 6). A lab's exit export includes the audit log (plan §5.1).

## Decision

- Use cases record audit events in the same transaction as the change (guide §6.6).
- A background job seals each tenant's events into its own hash chain. It takes unsealed events in ID order, gives each the next `seq`, and sets `hash` to the SHA-256 of `prev_hash` followed by the event's canonical JSON (RFC 8785). It runs every few seconds (guide §2 row 6, §6.6).
- Every day, each tenant's latest `seq` and `hash` are written as an anchor to write-once storage under Object Lock (guide §2 row 6, §6.6).
- The table is append-only. Triggers reject UPDATE, except setting the sealing columns once, and reject DELETE, except by the retention job's own role (guide §6.6).
- An event's `detail` holds IDs and hashes only, never clinical values (guide §6.6).

## Consequences

- A verifier recomputes a tenant's chain against its anchors, from the command line or the ops console (guide §6.6).
- The tenant export includes the chain, so a lab or an auditor can check it independently (guide §6.6).
- Opening a sensitive result writes a `result.viewed` event (guide §6.6; plan §6.5).
- Events are sealed seconds after the change, not at once. An alert fires if unsealed events are older than 5 minutes (guide §16.2).
- `platform` must always hold that every tenant's chain verifies end to end (guide §22.3).
- The hash-chained audit trail is in every LIS plan (plan §5.3).
