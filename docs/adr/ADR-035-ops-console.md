# ADR-035: The ops console: its own host and realm, operators, and setting up a lab

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §9.1 (the ops console's host), §22.3 (the operator actor, and
  the tenant registry's API) and §22.4 (setting a lab up from the ops console). Builds on ADR-015,
  ADR-020 and ADR-022
- **Changed by:** ADR-146, which has our own team manage a lab's sites and overrides

## Context

Iteration 1a.5 (guide §19) has our own team set up each Comply lab from the ops console, so that
a second lab can be set up in a day. Guide §9.1 puts the console at `ops.<domain>`, served by the
server like the staff web. ADR-015 gives our team an `ops` realm in Keycloak, with passkeys or
TOTP. Until now a lab was set up only by code: `TenantProvisioning`, run by the demo-tenant loader
and by tests, and `Subscriptions` for its plan.

Our team acts on many labs, but code running for one tenant never switches to another (guide
§6.3). Every change to a lab must still be in that lab's audit chain, under a real actor.

## Decision

- **Its own host.** The server serves the ops console on its own host,
  `labos.platform.ops-console.host`. A request to that host meets only the ops console's security
  chain; any other host meets the staff chain. So the staff web and the ops console never share
  a session cookie, a CSRF token or an origin, and a fault in one can't reach the other's session.
  The staff host refuses the ops API, and the ops host refuses the staff API.
- **Its own realm.** Operators sign in through the `ops` realm, with the same rules as staff: the
  server runs the sign-in and keeps the tokens, the browser holds an HttpOnly, SameSite=Strict
  session cookie, and a sign-in without a second factor is refused. An ops session lasts 8 hours
  at most.
- **The operator actor.** A new actor type, `operator`, is one of our team in the ops console. Its
  ID is their account in the `ops` realm. Whatever an operator changes in a lab is recorded in that
  lab's audit chain under them.
- **Operator permissions.** A permission can be marked as held by operators, the way ADR-031 marks
  those patients hold. No lab role holds an operator permission, and operators hold no other, so an
  operator never reads a lab's patients. For now every operator holds every operator permission:
  the team is one person. Roles within the team come when it grows, as Keycloak roles in the `ops`
  realm mapped to permissions in the policy layer (ADR-015).
- **The ops API** is under `/ops/v1/<module>/`, in each module's own contract (ADR-022). Its
  controllers declare operator permissions with `@Requires`, as the staff API does.
- **Setting up a lab** is one call, in `saas`: the tenant, its first site, its first lab admin and
  its plan with the renewal date. Platform creates the tenant through a public API, `Tenants`,
  and Keycloak invites the lab admin to set a password. It runs once for each idempotency key. A
  lab without a plan is never left behind: the plan is checked before the tenant is created.
- **Across labs**, the console's list of labs reads the global tenant registry, then each lab's
  plan inside that lab, one tenant at a time (guide §6.3).
- **Locally**, the ops console is `http://127.0.0.1:8080`, and the `ops` realm is reached at
  `http://127.0.0.1:8081`. `ops.localhost` is a different site from `localhost`, where Keycloak's
  staff realm is, and a SameSite=Strict cookie doesn't survive a sign-in that crosses sites.
  `127.0.0.1` is one site for both. In production the console is `ops.<domain>`, on the same site
  as Keycloak's `auth.<domain>`.

## Consequences

- An operator's work shows in each lab's audit chain, and can be told apart from the lab's own
  staff and from Lab OS itself.
- The ops console needs its own Keycloak client and realm in each environment, as configuration
  as code (guide §8.1).
- Reporting our own incidents to each lab's breach register from the console (ADR-034) is not in
  this iteration: until it is, we tell each lab by phone and email (`docs/runbooks/breach.md`).
- Support sessions (guide §8.5) remain the only way our team will ever see a lab's data, and they
  are not built yet.

**If accepted:** update guide §9.1, §22.3 and §22.4.
