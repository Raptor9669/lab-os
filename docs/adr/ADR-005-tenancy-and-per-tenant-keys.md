# ADR-005: Tenancy and per-tenant keys

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §5.1, §6.1 principles 7 and 12, §6.3, §6.5; implementation guide v1.0 §2 rows 4 and 7, §6.1–§6.3, §6.5, §7.2, §13.2

## Context

Lab OS is multi-tenant from day one, and each lab is a separate data fiduciary (plan §6.1 principle 7). We never move a lab's data between tenants (plan §5.1). A forgotten filter must not return another lab's data (guide §2 row 4). When a contract ends we must delete the lab's data, but Object Lock blocks deleting signed reports before their retention ends (plan §5.1; guide §2 row 7).

## Decision

- A tenant is a legal entity (data fiduciary), and sites belong to a tenant. An Enterprise organisation can hold several tenants, one per legal entity (plan §6.1 principle 7, §5.1).
- Even a Solo lab has an organisation, a legal entity and a site (plan §6.1 principle 12).
- Tenancy fails closed: row-level security on every tenant table, the tenant set in every transaction, and a CI check (guide §2 row 4, §6.3).
- The app connects as `labos_app`, which owns no tables, so the policies always apply. Only migrations run as the owner (guide §6.1, §6.3).
- No code path turns row-level security off. Cross-tenant work loops over tenants and sets each one in turn (guide §6.3).
- Each tenant has its own keys: a multi-Region KMS key with a replica in Hyderabad, and a Tink keyset for field-level encryption of HIV, genetic and PCPNDT data (plan §6.5; guide §6.5).
- Files use SSE-KMS with the tenant's key. Tenant secrets are encrypted with the tenant's keyset (guide §6.5).
- Deleting a tenant's data means destroying its keys (guide §2 row 7).

## Consequences

- With no tenant set, no row matches, so a missing tenant returns nothing (guide §6.3).
- `RlsCoverageTest` fails the build if a tenant table lacks a policy, or a table without `tenant_id` is not on the global list (guide §6.3).
- A probe calls every endpoint as another tenant and expects 404 (guide §13.2, §7.2). Automated tests prove isolation on every query path (plan §6.5).
- Indexes on tenant tables start with `tenant_id` (guide §6.2).
- Tenant deletion: deliver the export, delete rows and unlocked files, then schedule key deletion (KMS waits 7 to 30 days). Signed reports still under Object Lock can then never be read. The deletion certificate says so, and gives the date backups age out (guide §6.5).
- On shared cloud hosting, row-level security and per-tenant keys keep tenants apart (plan §6.3).
- Growing from Solo to Chain is a configuration change, not a migration (plan §6.1 principle 12).
