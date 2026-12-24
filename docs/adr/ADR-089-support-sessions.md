# ADR-089: Support sessions

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §8.5 (the configuration scope comes later), §22.4 (what `saas`
  owns and offers). Builds on ADR-006 and ADR-035
- **Changed by:** ADR-138, which audits what is looked at in a session

## Context

We see a lab's data only through a support session its lab admin approves: time-limited, limited
in scope and fully audited (plan §5.1, ADR-006, guide §8.5). Operators sign in to the ops console
on its own host and realm (ADR-035), and never see a lab's data there. The staff web is the only
place a lab's data is shown, and the policy refuses support actors until sessions exist.

## Decision

**Requesting.** An operator requests a session for one lab in the ops console
(`saas.support-session.request`): a scope, a reason of at most 500 characters, and a duration from
15 minutes to 4 hours. The request records the operator and their name. One the lab admin hasn't
decided within 24 hours lapses. The operator may withdraw it until it is decided.

**Approving.** The lab admin sees the requests and sessions on the staff web's Support access page
(`saas.support-session.approve`), and approves or refuses each. Approving starts the session at
once: it ends at the start plus the duration requested, whatever happens. The lab admin, or the
operator, may end it sooner. Each step is audited, and `SupportSessionStarted` and
`SupportSessionEnded` are published. A task at the end time records the session ended, as the
system, so the event is published even if no one acts.

**Entering.** While the session is active, its operator opens the lab from the ops console. The
server issues a single-use entry code, kept only as a hash and good for 60 seconds, in a link to the
staff web's host. Following it starts a staff-web session for the support actor: the lab is fixed,
and the actor is `support`, with the operator's ID. Every request checks the session in the
database first, so one ended or past its time stops at once and the browser is signed out. Every
audit event in the session carries `actor_type = support`. The staff web shows a banner with the
scope and the end time throughout. A link used twice or too late leads to a page saying so, and a
session that ends says it ended: neither sends the operator to the lab's own sign-in. The ops
console opens the lab in a tab of its own, which cannot reach back into the console.

**What support may do.** A permission says whether support holds it in a read-only session. The
read-only scope holds the lab's view permissions, never the permissions to see sensitive results
(ADR-079), and nothing that changes anything. Sites don't limit it.

**The configuration scope comes later.** Changing a lab's settings for it needs each configuration
use case to record a support actor, where today each records a staff member. Until that work is
done, a request names the read-only scope, and the database refuses any other.

## Consequences

- No standing access: outside an active session, an operator sees only the lab's metadata.
- `platform` defines the support actor, the permission flag and the check of a session
  (`SupportAccess`); `saas` owns the sessions and implements the check.
- The server needs the staff web's public address, `labos.saas.support.staff-web-url`, to build the
  entry link.
- Counsel should confirm that this model meets the DPA's support-access clause.
