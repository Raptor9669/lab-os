# ADR-004: FHIR at the boundary

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §3.1, §4.3, §5.1, §6.1 principles 2 and 4, §7.3, §10.2, §12.2 rule 3; implementation guide v1.0 §3, §7.3, §7.4

## Context

Lab OS exchanges data with ABDM, clinic and hospital systems, partners and, later, the patient super app (plan §4.3, §6.1 principle 2, §10.2). ABDM uses FHIR R4 with NRCeS profiles (plan §4.3). Inside, the data model has to fit lab workflows (plan §6.1 principle 4).

## Decision

- Relational inside, FHIR outside. The internal data model is built for lab workflows. Every external boundary speaks FHIR R4 with ABDM/NRCeS profiles (plan §1, §6.1 principle 4).
- Coding uses LOINC, UCUM and SNOMED CT (plan §1).
- HAPI FHIR provides the models and the validator with the ABDM/NRCeS profiles (plan §7.3).
- The `integration` module maps internal records to FHIR R4 resources with the NRCeS profiles: Patient, Practitioner, Organization, ServiceRequest, Specimen, Observation, DiagnosticReport, and DocumentReference for the signed PDF (guide §7.4).
- The mapping is built in Phase 1, because the tenant export uses FHIR Bulk Data (NDJSON). ABDM in Phase 2 and the public API in Phase 3 reuse it (guide §7.4).
- OpenAPI is used internally and FHIR profiles externally. Both are validated in CI, versioned, and given deprecation windows (plan §12.2 rule 3).

## Consequences

- CI validates the generated resources with the HAPI FHIR validator, against the NRCeS implementation guide pinned by version (guide §7.4, §3).
- The FHIR endpoints (`/fhir/R4`) follow published deprecation windows (guide §7.3).
- Clinic orders arrive as FHIR ServiceRequest. Results go back as DiagnosticReport plus the signed PDF (plan §3.1, §10.2).
- A lab can export everything at any time as FHIR bulk data, alongside CSV, signed PDFs and the audit log (plan §5.1).
- Every external interface reuses the one mapping in `integration`, built once (guide §7.4).
