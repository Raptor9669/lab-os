# ADR-002: Modular monolith

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §6.1 principle 3, §6.6, §6.7, §8, §12.2 rule 1; implementation guide v1.0 §2 row 2, §5.1, §6.1, §22.1, §22.11

## Context

One developer builds Lab OS. It must stay fast as labs join and easy to change as the product family grows (plan §6.7). Module boundaries should let a future hire own a module, or let a module become its own service, without a rewrite (plan §6.7).

## Decision

- Lab OS is one deployable unit with enforced module boundaries (plan §6.1 principle 3). Each module is a Spring Modulith application module (plan §8).
- Modules talk to each other only through public interfaces and events, and tests enforce this (plan §12.2 rule 1).
- A module's base package is its public API. Everything in its sub-packages is internal (guide §5.1).
- Each module lists the modules it may depend on (guide §5.1, §22.1). When a lower module needs something from a higher one, the lower module defines an interface and the higher one implements it (guide §5.1).
- One PostgreSQL database, with one schema per module. A module reads and writes only its own schema. There are no foreign keys between modules, except to tenant, site and user (guide §2 row 2, §6.1).
- Reporting reads use `rpt_*` views that a module publishes for the purpose (guide §6.1).
- A module is extracted into its own service only when scale or team ownership demands it (plan §6.1 principle 3).

## Consequences

- Spring Modulith's verification runs in CI. It fails the build on a dependency cycle or on any access to another module's internals (guide §5.1).
- The database enforces the same boundaries Spring Modulith checks in code, so a module can later become its own service (guide §2 row 2).
- Other cross-module references are plain UUID columns, which the writing module checks through the owning module's API (guide §6.1).
- Listening to a module's events counts as depending on it. So, for example, downstream modules move an order item's status through `OrdersApi` rather than `orders` listening to their events (guide §22.1, §22.11).
- The proposed capacity before splitting out services is about 200 labs and 50,000 samples a day (plan §6.6).
- Beyond that, growth follows plan §6.7: scale up first, then split out PDF rendering and signing, the Lab Connect gateway, notifications and integrations, and analytics as services built from the same codebase. The clinical core stays one unit (plan §6.7).
