# ADR-091: The tenant export

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §7.4 (what the FHIR mapping covers in Phase 1), §15.3 (the
  exports store), §22.4 (`tenant_export` and the export's contents). Builds on ADR-004 (FHIR at the
  boundary), ADR-048 (write-once files) and ADR-090
- **Changed by:** ADR-141, which exports a voided report as `entered-in-error`

## Context

Plan §4.2 and §5.1 promise tenant exit: a lab can export everything at any time, as FHIR bulk data,
CSV, its signed PDFs and its audit log, and plan §5.2 says exports work even after a downgrade.
Guide §22.4 puts the export in `saas`, zipped in an exports bucket behind a 7-day link, and §6.4
says the export carries the audit chain so a lab or an auditor can check it on their own.

The lab's data lives in 15 modules' schemas, 122 tables, and each module may read only its own
(CLAUDE.md). The signed PDFs are in the write-once store, under Object Lock until their retention
ends; an export must not be, because it is a copy meant to go away.

## Decision

**Who and when.** The lab admin asks for an export in the staff web, at any time, on any plan:
`saas.export.manage`, for the statutory purpose, never behind an entitlement. One export is
prepared at a time; asking while one is being prepared returns that one. Asking, preparing,
downloading and expiry are audited.

**Preparing.** A one-time task, as the system in the lab's tenant, builds the zip into a temporary
file and moves it into the exports store, so its size never sits in memory. Each module
contributes its own share as a `TenantExportPart` bean, which `platform` defines:

- its tables, as CSV: every table of its own schema that has a `tenant_id`, all columns, read
  under row-level security, except the tables and columns it excludes: secrets (sealed gateway
  secrets, wrapped keysets, the hashes of tokens, codes and requests, name search tokens) and
  transient working copies whose content the export holds elsewhere (signing batches' documents,
  print jobs' data, device messages' payloads). A part that excludes what its schema doesn't have
  stops the export;
- files and FHIR resources of its own, written through the archive it is handed.

Reading a schema's tables generically, by the module's own declaration, keeps the rule that a
module reads only its own schema: `platform` runs the query, and only for the schema the module
names.

**Contents.** The zip holds:

- `README.txt`, saying what each folder is and how to check the audit chain;
- `manifest.json`: the lab, when the export was made, and each file's path, SHA-256 and row count;
- `csv/<schema>/<table>.csv`: RFC 4180, UTF-8, a header row; times in UTC ISO 8601, binary values
  in hex;
- `fhir/<Resource>.ndjson`: FHIR R4 in the Bulk Data format, one resource a line: Organization (the
  lab), Location (its sites), Patient, Practitioner, ServiceRequest (each test ordered), Specimen,
  Observation (each parameter's current value), DiagnosticReport (each report with a signed
  version) and DocumentReference (each signed version's PDF). References use our IDs. A
  DiagnosticReport names its visit, as its tests' ServiceRequests do, and carries its signed PDF;
- `files/<kind>/<name>`: every stored file a record names, byte for byte, as the write-once store
  keeps it: the signed report PDFs, prescriptions and reference labs' reports, and accreditation
  symbols;
- `audit/chain.ndjson`: every sealed audit event in `seq` order, with the canonical JSON that was
  hashed, `prevHash` and `hash`, so that SHA-256(prevHash ‖ canonical JSON) can be recomputed for
  each event; and `audit/anchors.csv`, the daily anchors.

All files are read in one read-only, repeatable-read transaction, so they agree as of one moment.

**The link.** The export is ready for 7 days. Within them the lab admin downloads it from the
staff web, signed in; a one-time task at the end of the 7 days deletes the file and marks the
export expired. `TenantExportReady` is published when it is ready.

**The exports store.** A store of its own, not the write-once store: files that can be deleted.
Locally a folder under `tools/dev/.state/`; in production an S3 bucket encrypted with the tenant's
key, with a lifecycle rule of 8 days behind the task, added with the AWS infrastructure.

**FHIR in Phase 1.** `integration` maps to base FHIR R4. Claiming the NRCeS profiles, and
validating against them with the HAPI validator in CI (guide §7.4), comes with ABDM in Phase 2,
when the profiles are pinned; until then the resources carry no `meta.profile`. Listing a
DiagnosticReport's Observations, and LOINC codes on Observations, come with that profile work:
today a report's results are found through its visit number.

## Consequences

- A downgraded or departing lab exports exactly as any other.
- A new tenant table is exported as soon as its module's schema has it; a new secret column must be
  excluded in the module's part, which the review checklist asks about.
- An export of a large lab takes minutes and holds one snapshot open while it runs.
- The export is the lab's whole record, so only the lab admin may ask for it or download it.
- Counsel should confirm that the export meets the DPA's return-of-data clause.
