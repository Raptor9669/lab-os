# ADR-019: Consent artefacts modelled on ABDM's, with purposes for doctors and the super app

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.2, §6.1 (Phase 0 list), §8 (`consent`), §9.3, §10.2, §10.3; implementation guide v1.0 §19, §22.8

## Context

DPDP requires consent for each specific purpose, and withdrawing it must be as easy as giving it (plan §4.2). The future super app can reach lab data two ways: through ABDM, with the lab as HIP and the app as a PHR app, or directly, through the public API, for labs on Lab OS that chose to be listed (plan §10.3). Doctors should see cumulative results only from labs the patient has agreed to share with them (plan §10.2).

## Decision

- The `consent` module keeps a consent ledger by purpose, and consent artefacts for sharing with doctors and the super app, modelled on ABDM's (plan §8).
- An artefact follows ABDM's model: purpose, data types, date range, expiry and revocation (plan §10.3).
- For the direct route, the patient grants the app a consent artefact, and Lab OS checks it before serving data through the public API (plan §10.3).
- The ABDM and direct routes share one consent mechanism, so Lab OS runs one consent engine, not two (plan §10.3).
- Release 1a sets consent purposes and an artefact format that also cover sharing with doctors and the super app, even before those are used (plan §9.3).
- Purposes come from the notice the lawyer approves. Examples are testing and reporting, each delivery channel, reminders, ABDM sharing, and sharing with the future super app (guide §22.8).

## Consequences

- Consent is per purpose and tied to the exact notice version shown. Withdrawing takes no more steps than giving (guide §22.8).
- Anything that needs consent checks it at the moment it acts (guide §22.8).
- Consent records link to `identity` patients, so a Comply lab that moves to the full LIS keeps its patients' consents (guide §19).
- Cumulative results reach a doctor only from labs the patient has agreed to share with that doctor (plan §10.2).
- The super app's view across labs is built only from consented records, never from our access as processor (plan §10.3).
- The consent artefact format is one of the decisions to get right in Phase 0, because it is expensive to change later (plan §6.1).
