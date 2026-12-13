# ADR-006: Data roles, the DPA and support access

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §4 (preamble), §4.2, §5.1, §6.5, §9.2; implementation guide v1.0 §8.5, §12.1, §22.4, §23.4

## Context

Lab OS processes patients' personal data for many labs, and DPDP gives duties both to each data fiduciary and to its processor (plan §4.2). The data roles, the processing agreement and the DPDP artefacts need a lawyer's sign-off in Phase 0 (plan §4 preamble). We must be able to support labs without standing access to their data (plan §5.1; guide §8.5).

## Decision

- Each lab (tenant) is the data fiduciary for its patients. Our company is its data processor under a written data processing agreement (DPA) (plan §1, §5.1).
- We sign a DPA with every lab. We process data only on the lab's instructions and apply the safeguards. We list our sub-processors, tell the lab about a breach fast enough for it to meet its own deadlines, help it answer rights requests, and return or delete its data when the contract ends (plan §4.2).
- We never use a lab's identifiable data for our own purposes, and never move it between tenants. Cross-tenant statistics, if ever offered, use only anonymised aggregates the contract allows (plan §5.1).
- We see a lab's data only through a support session that the lab's admin approves. Sessions are time-limited, limited in scope and fully audited (plan §5.1, §6.5).
- A session request names one tenant, a scope (read-only or configuration), a reason and a duration of at most 4 hours (guide §8.5).
- A lab can export everything at any time: FHIR bulk data, CSV, the signed PDFs and the audit log. When the contract ends we delete its data, destroy its keys and give it a deletion certificate (plan §5.1).

## Consequences

- There is no standing access. Outside a session, ops sees only tenant metadata: plan, usage and Lab Connect status (guide §8.5).
- An active session shows on the lab's admin page, and every action is audited with `actor_type = support` (guide §8.5).
- The lab stays answerable to its patients and the Board (plan §4.2).
- Every outside provider goes on the sub-processor list, with where it stores data (guide §12.1).
- On an incident we tell CERT-In within 6 h, tell the affected labs at once, and help each lab send the Board its detailed report within 72 h (plan §6.5).
- Production data, lab documents with patient details, unscrubbed analyzer captures and secrets never go into an AI coding tool, because that would breach our DPAs (guide §23.4).
- `saas` must always hold that exports work, and that a support session needs approval and ends on time (guide §22.4).
- Counsel signing off the DPA template is a Phase 0 exit criterion (plan §9.2).
