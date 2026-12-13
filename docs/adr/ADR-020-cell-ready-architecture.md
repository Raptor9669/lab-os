# ADR-020: Cell-ready architecture

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §6.1 principle 14, §6.3, §6.6, §6.7, §12.2 rule 13; implementation guide v1.0 §5.5, §5.7, §6.3, §22.9

## Context

Lab OS must stay fast as labs join (plan §6.7). The proposed capacity before splitting out services is about 200 labs and 50,000 samples a day across the platform (plan §6.6). Beyond about 200 labs, or for the first dedicated instance, the platform is to run as cells: identical copies, each serving a group of tenants (plan §6.7).

## Decision

- No query in the core spans tenants (plan §6.1 principle 14, §6.7, §12.2 rule 13).
- Every API call and every Lab Connect device resolves its tenant first, so routing to a cell is one lookup (plan §6.7).
- Shared reference data (the India base catalogue, the analyzer driver library, rule-packs and code maps) is published as versioned packages that each cell imports, not read live from a central database (plan §6.7, §12.2 rule 13).
- Truly global functions (the tenant directory, our own subscription billing and public report verification) live in a small separate service (plan §6.7).
- Cells come only when measurements call for them, after scaling up and splitting out the heavy parts (plan §6.7).

## Consequences

- Capacity grows by adding cells, and an outage touches only one cell (plan §6.7).
- A small directory routes each tenant to its cell. An Enterprise dedicated instance is a cell with one tenant (plan §6.7, §6.3).
- Row-level security and one schema per module already push towards having no cross-tenant queries (plan §6.7).
- Work that spans tenants, such as the ops console, usage metering and jobs, loops over tenants and sets each one in turn (guide §6.3, §5.5).
- Rule-packs are versioned YAML files loaded at each deployment (guide §5.7). The base catalogue is reviewed CSV loaded by a versioned import (guide §22.9).
