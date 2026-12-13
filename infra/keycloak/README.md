# Keycloak realms

`staff-realm.json` is the staff realm for local development and tests of the sign-in itself
(implementation guide §4, §8.1). `./dev up` imports it into the local Keycloak.

- **Client `labos-staff-web`:** the server's confidential client, with PKCE, for the authorization
  code flow it runs on the staff web's behalf. Its secret, `local-development-only`, works only
  against this container.
- **Organizations are labs.** An organization's alias is its tenant's slug, and sign-in maps a
  person's organizations to their accounts in those labs. `demo-diagnostics` is the demo tenant.
- **Demo staff,** one per standard role, all with the password `demo`: `admin`, `desk`,
  `phlebotomist`, `technologist`, `signatory`, `quality` and `accounts`. Their IDs are fixed,
  because the demo tenant's accounts use them as the Keycloak subject
  (`server/src/dev/kotlin/com/labos/dev/DemoTenant.kt`).

Production realms are managed as infrastructure code with real secrets, never from this file.
