# ADR-152: Records stay readable after a downgrade

- **Status:** Accepted: plan §5.2 already decides it
- **Date:** 2026-12-23
- **Changes:** ADR-008 (what an entitlement answers)

## Context

Plan §5.2 says data in a module a lab stops paying for becomes read-only. A lab moved to Comply could no longer open its own
old bills and reports, though it must keep them for years.

## Decision

1. **`Entitlements.requireReadable`** lets a use case that only reads go on for a feature the lab's plan includes, or once
   included, by a plan or an add-on. Everything that writes, or starts new work, asks `require` as before.
2. **The staff web keeps the screens that show records** and says on each that nothing there can be changed. The navigation keeps
   those entries and drops the rest.
3. **"Once had" is worked out from the subscriptions and overrides already kept**, so nothing new is stored.

## Consequences

- A button on such a screen that would change something is refused by the server with the plan message.
- A patient's own report links work as before, since they never asked about the plan.
