# Keycloak realms

`staff-realm.json` is the staff realm for local development and tests of the sign-in itself
(implementation guide §4, §8.1). `./dev up` imports it into the local Keycloak.

- **Client `labos-staff-web`:** the server's confidential client, with PKCE, for the authorization
  code flow it runs on the staff web's behalf. Its secret, `local-development-only`, works only
  against this container.
- **Organizations are labs.** An organization's alias is its tenant's slug, and sign-in maps a
  person's organizations to their accounts in those labs. `demo-diagnostics` is the demo tenant.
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

Production realms are managed as infrastructure code with real secrets, never from this file.
