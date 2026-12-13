# ADR-021: One patient app codebase for the lab-branded app and the super app

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §5.3, §7.3, §9.7, §9.8, §10.3; implementation guide v1.0 §21

## Context

Chain and Enterprise labs can buy a lab-branded patient app, Android first, in Phase 4 (plan §5.3, §9.7). Our company will launch its own patient super app later (plan §9.8). The two have different data roles: in the lab-branded app the lab is the fiduciary, and in the super app our company is (plan §10.3).

## Decision

- The lab-branded patient app and the super app share one codebase with two modes (plan §10.3):
  - lab-branded: a single lab, where the lab is the fiduciary and we are its processor
  - super app: many labs, where our company is the fiduciary
- They ship under different names and legal set-ups, so the screens are built once (plan §10.3).
- When the app starts, it reuses public API v1, the patient OAuth realm, the consent ledger, events and webhooks, the shared Kotlin module made multiplatform for iOS, and design tokens (plan §10.3).

## Consequences

- Android uses native Kotlin with Jetpack Compose and a shared Kotlin module (models, API client, offline sync). The phlebotomist app uses it first, and the super app reuses it (plan §7.3, §10.3; guide §21).
- The shared module becomes Kotlin Multiplatform when iOS arrives (plan §7.3).
- Nothing in the core is specific to the super app, and the app gets no special access (plan §10.3).
- Left until the app starts: how mini-apps are hosted, when to add iOS, which consumer features to offer, and how bookings are routed between listed labs (plan §10.3).
- Compliance added then includes e-commerce marketplace duties, split settlements through an RBI-authorised payment aggregator, telemedicine rules if it offers consultations, Play Store health-app declarations, IRDAI/RBI rules, and DPDP children's-data rules (plan §10.3).
