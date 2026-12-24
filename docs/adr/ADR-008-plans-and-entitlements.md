# ADR-008: Plans and entitlements

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §5.2, §5.3, §6.1 principle 12, §7.3, §14 Q7; implementation guide v1.0 §5.1, §9.4, §14.2, §22.3, §22.4, §22.11
- **Changed by:** ADR-146, which has compliance features come with the feature they belong to, and adds overrides in
  the ops console; ADR-152, which keeps records readable once a plan leaves their feature out

## Context

Lab OS is sold to labs of every size, from a one-room lab to an enterprise (plan §1). A lab must be able to move up a plan at any time without migrating data (plan §5.2). Everything a lab needs to stay legal must be in every LIS plan (plan §5.2).

## Decision

- One codebase carries every feature. There are five plans: Comply, Solo, Lab, Chain and Enterprise (plan §1, §5.2).
- Every plan runs the same build and the same data model. A plan is only a set of entitlements: feature flags plus limits on sites, users, analyzers, collection centres and visits (plan §6.1 principle 12).
- Compliance features are never behind a plan. Everything a lab needs to stay legal is in every LIS plan, Solo included. Comply includes only the privacy kit (plan §5.2, §5.3).
- An entitlement service in the `saas` module checks features and limits in one place, for the API and the UI. No code checks a plan's name (plan §7.3; guide §22.4).
- `platform` defines the `Entitlements` and `UsageMeter` interfaces, and `saas` implements them (guide §5.1, §22.3).
- Upgrades take effect at once; downgrades at renewal. Data in a module a lab stops paying for becomes read-only, and exports always work (plan §5.2).

## Consequences

- Growing from Solo into Chain is a configuration change, not a migration (plan §6.1 principle 12).
- The UI reads the tenant's entitlements once per session and hides or marks features outside the plan. The server enforces them anyway (guide §9.4).
- Entitlements decide which features a plan includes. Feature flags decide whether a built feature is switched on. They are kept separate (guide §14.2).
- `orders` calls `UsageMeter` for each visit, which feeds the plan limits (guide §22.11). Above a plan's monthly visit limit, the lab pays per extra visit or moves up a plan (plan §5.2).
- Plans are stored as versioned data (`plan`, `plan_version`) in `saas` (guide §22.4). The prices and limits are launch hypotheses still to be tested with labs (plan §5.2, §14 Q7).
