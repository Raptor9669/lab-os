# Keycloak realms

## The staff realm

`staff-realm.json` is the staff realm for local development and tests of the sign-in itself
(implementation guide §4, §8.1). `./dev up` imports it into the local Keycloak.

- **Client `labos-staff-web`:** the server's confidential client, with PKCE, for the authorization
  code flow it runs on the staff web's behalf. Its secret, `local-development-only`, works only
  against this container.
- **Client `labos-server`:** the server's own service account, which keeps labs and their staff
  in step with Keycloak (`KeycloakStaffDirectory`). It holds only the realm-management roles
  manage-realm, for organizations, and manage-users and view-users, for people, and its tokens
  carry only those roles, plus the admin API's audience from the `kc-admin-api` scope. Its secret
  is also `local-development-only`.
- **Organizations are labs.** The server creates a lab's organization when it provisions the
  tenant, with the slug as both name and alias, and makes the lab admin a member; sign-in maps a
  person's organizations to their accounts in those labs. So this file has no organizations:
  `./dev up` creates `demo-diagnostics` for the demo tenant.
- **One name field.** The user profile has a single "Full name" (Keycloak's first name), because
  many people in India have one name. A new person's username is their email address.
- **Demo staff,** one per standard role, all with the password `demo`: `admin`, `desk`,
  `phlebotomist`, `technologist`, `signatory`, `quality` and `accounts`, and `newcomer` at the
  front desk. Their IDs are fixed, because the demo tenant's accounts use them as the Keycloak
  subject (`server/src/dev/kotlin/com/labos/dev/DemoTenant.kt`).
- **A second factor for everyone** (guide §8.1). The `staff browser` flow asks for the username
  (organizations are identity-first), then the password, then a one-time code. Someone without
  an authenticator sets one up first. Each step names itself in the ID token's `amr` claim
  (`pwd`, `otp`), and the server refuses a sign-in without a second factor. Keycloak leaves the
  code out of `amr` on the sign-in that set the authenticator up, so a newcomer signs in once
  more. The references stay valid for 12 hours, the longest a Keycloak session lasts, so a
  silent sign-in later in a shift still shows both factors. Each code works once.
- **The demo authenticator.** Every demo staff member but `newcomer` has a TOTP credential with
  the key `NRQWE33TFVSGK3LPFV2G65DQEE`; `./dev otp` shows its current code.

## The ops realm

`ops-realm.json` is our own team's realm, for the ops console (ADR-015, ADR-035). `./dev up`
imports it too; a Keycloak started before the file existed imports it at its next start
(`docker compose --file tools/dev/compose.yaml restart keycloak`).

- **Client `labos-ops-console`:** the server's confidential client, with PKCE, for the ops
  console's sign-in. Locally the console is `http://127.0.0.1:8080`, or `http://127.0.0.1:5174`
  with `./dev ops`: another site than the staff web's `localhost`, and the same site as this
  realm when it is reached at `http://127.0.0.1:8081`. Its secret is `local-development-only`.
- **No organizations.** Everyone in this realm is one of our team, an operator; the server holds
  their permissions.
- **A second factor for everyone,** as in the staff realm: the `ops browser` flow asks for the
  password and then a one-time code, and its references stay valid for 8 hours, the longest an
  ops session lasts.
- **The demo operator,** `operator` with the password `demo`, has the demo authenticator too.

Production realms are managed as infrastructure code with real secrets, never from these files.
