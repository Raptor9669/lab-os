# ADR-015: Keycloak organisations, a policy layer and server-side sessions

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.8, §6.5, §7.3; implementation guide v1.0 §2 row 9, §8.1–§8.4

## Context

Staff log in through Keycloak with MFA, and sessions time out on shared lab PCs (plan §6.5). Access combines roles with purpose-based rules in a policy layer (plan §4.8, §6.5, §7.3). Front desks share PCs between staff, and the browser should hold no tokens (guide §2 row 9).

## Decision

- Each tenant is a Keycloak Organization in the `staff` realm. Our team uses an `ops` realm with passkeys or TOTP. A `patient` realm comes in Phase 3 (guide §2 row 9, §8.1).
- Keycloak holds broad roles. Permissions and purpose live in our policy layer (guide §2 row 9).
- Tokens carry the user, the organization (tenant) and site memberships, but not permissions (guide §8.1).
- Sessions are server-side. The server runs the sign-in, keeps the tokens, and gives the browser an HttpOnly, Secure, SameSite=Strict session cookie plus a CSRF token. Sessions are stored in PostgreSQL (guide §2 row 9, §8.2).
- On enrolled shared PCs, users switch with a 6-digit PIN after a full sign-in with MFA at the start of their shift (guide §2 row 9, §8.3).
- Every use case calls `policy.require(permission, resource, purpose)`. Anything not allowed is denied (guide §8.4).

## Consequences

- MFA is required for all staff (guide §8.1).
- Shared PCs lock after 5 idle minutes, which each tenant can change. A session lasts 12 hours at most (guide §8.2).
- PINs are hashed with Argon2id. Five wrong attempts lock the PIN until the next full sign-in (guide §8.3).
- Every action records the real user. Signing a report still needs the signatory's DSC PIN or eSign OTP (guide §8.3).
- Permissions are named `<module>.<resource>.<action>`. Standard roles ship with the product, and Enterprise tenants can define their own (guide §8.4).
- Break-glass access needs a written reason, is time-limited and audited, and is queued for the lab admin to review (guide §8.4; plan §6.5).
- Every controller method carries `@Requires(permission)`, and an ArchUnit test fails the build if one is missing (guide §8.4).
- Realms, clients, flows and roles are configuration as code (guide §8.1).
