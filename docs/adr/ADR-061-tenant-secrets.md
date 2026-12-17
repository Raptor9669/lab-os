# ADR-061: Tenant secrets, sealed with each lab's own keyset

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §6.5 (how tenant secrets are sealed), §22.3 (`tenant_keyset`). Requirement REQ-SEC-010
  Builds on ADR-009 (AWS, KMS)

## Context

Guide §6.5: tenant secrets, such as payment-gateway keys and messaging credentials, are encrypted
with the tenant's keyset and stored in the database. The keyset is Google Tink's, one per tenant,
stored encrypted under the tenant's KMS key and cached in memory for a few minutes. Each value's
associated data names its tenant, table and row, so an encrypted value can't be moved to another
row. The first such secret is a lab's payment-gateway account (ADR-062).

## Decision

**`TenantSecrets`, in `platform`.** `seal(secret, context)` and `open(sealed, context)` work for
the current tenant. The associated data is the tenant's ID and the `context`, which the caller
names as `<schema>.<table>/<row ID>`, so a sealed value opened for another tenant, table or row
fails rather than reading another lab's secret.

**One Tink keyset per tenant,** AES-256-GCM, made on first use and kept in
`platform.tenant_keyset`, encrypted under a key-encryption key with the tenant's ID as associated
data. The keyset is made in a transaction of its own, so it exists before anything sealed with it
does, whether or not the caller's transaction commits; two servers making one at once keep the
first. Opened keysets are cached for five minutes.

**The key-encryption key is named by each environment,** as Lab Connect's device CA is (ADR-042):
`local`, a Tink keyset in a file made on first start, for development and tests; production's is
the tenant's KMS key, which comes with the AWS infrastructure, so a server that names none
doesn't start. The table records which key wrapped each keyset, so keys can be rotated later.

## Alternatives considered

- **The JDK's AES-GCM with one key for everything.** One leaked key would open every lab's
  secrets, and it leaves the guide's per-tenant keys and key rotation to be built by hand.
- **Secrets in AWS Secrets Manager.** A call for every secret, per tenant, costs more and still
  needs a per-tenant record of which secret is whose.

## Consequences

- Losing the key-encryption key loses every tenant's secrets: labs connect their gateways again.
  Production's KMS keys are multi-Region with a replica in Hyderabad (guide §6.5).
- A secret is sealed for one row: copying it to another needs it opened and sealed again.
