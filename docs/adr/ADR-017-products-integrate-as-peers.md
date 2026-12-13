# ADR-017: Products integrate as peers

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.3, §6.1 principles 2 and 13, §9.6, §10.2, §12.2 rules 11–12, §13, §14 Q12; implementation guide v1.0 §5.4, §7.3, §21

## Context

Doctors using Clinic-OS order tests from labs on Lab OS and get status updates and results back (plan §10.2). Both products keep changing and must not break each other (plan §13). Any other clinic or hospital system should be able to integrate the same way (plan §10.2).

## Decision

- No back doors. Every client uses the same versioned, consent-gated public APIs: our portals, the phlebotomist app, Clinic-OS, the future super app and partners (plan §6.1 principle 2).
- Clinic-OS talks to Lab OS only through the public API. There is no shared database and no internal shortcut (plan §10.2).
- Our products integrate only through published, versioned contracts (OpenAPI, FHIR profiles, CloudEvents). Shared code is versioned libraries that each product upgrades on its own schedule (plan §12.2 rules 11–12, §6.1 principle 13).
- A clinic tenant and a lab tenant are linked by an explicit tenant connection that either side can end. It records the commercial terms, the tests that can be ordered and where results go (plan §10.2).
- A clinic can connect to several labs, and the patient chooses the lab for each order (plan §10.2).
- Orders come in as FHIR ServiceRequest. Status events (collected, partly resulted, final, amended, critical) and the DiagnosticReport with the signed PDF go back (plan §10.2).
- Consumer-driven contract tests from Clinic-OS run in Lab OS's CI (plan §10.2, §12.2 rule 11).

## Consequences

- Either product can change inside without breaking the other, and each can use its own stack (plan §10.2).
- A change that would break Clinic-OS fails the Lab OS build (plan §10.2).
- Outgoing events get a versioned JSON Schema and a CloudEvents envelope, and webhooks carry HMAC signatures (guide §5.4, §21). The public API follows published deprecation windows (guide §7.3).
- Critical values go to the ordering doctor's system electronically. The phone call and call log stay mandatory (plan §10.2).
- No commissions or referral payouts, and no report ranks doctors by revenue. The fetal-sex block and sensitive-test release policy apply on every doctor interface (plan §10.2, §4.3).
- Clinic-OS ordering arrives in Phase 3 (plan §9.6). Clinic-OS's stack, whether it is live, and whether shared staff get one login are open (plan §14 Q12).
