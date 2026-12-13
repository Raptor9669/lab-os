# ADR-018: Practitioner identity anchored on HPR ID and council registration

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §6.1 (Phase 0 list), §8 (`identity`), §10.2, §10.3, §11; implementation guide v1.0 §7.4, §22.11

## Context

Lab OS records referring doctors now, and from Phase 3 takes orders from doctors in Clinic-OS and other clinic systems (plan §10.3). Both products must recognise the same doctor without a shared user table (plan §10.2). A name alone does not identify a doctor (plan §11).

## Decision

- Both products recognise a doctor by their HPR ID (ABDM's Health Professional Registry) plus their council registration (plan §10.2, §11).
- Each product keeps its own practitioner record and links through that ID, not through a shared user table (plan §10.2).
- The `identity` module holds a practitioner index anchored on HPR ID and council registration, for referring and ordering doctors (plan §8).

## Consequences

- Doctors are never identified by name alone (plan §11).
- The practitioner identity model is one of the decisions to get right in Phase 0, because it is expensive to change later (plan §6.1).
- It serves referring doctors now and Clinic-OS orders in Phase 3 (plan §10.3).
- The referring doctor is recorded only for report copies and service analytics, with no commissions (plan §11; guide §22.11).
- The FHIR mapping includes the Practitioner resource (guide §7.4).
