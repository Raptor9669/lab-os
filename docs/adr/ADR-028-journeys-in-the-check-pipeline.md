# ADR-028: End-to-end journeys run in the check pipeline, against the local stack

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §14.1 (the Playwright journeys run in the staging pipeline); §4 (the local containers)

## Context

Guide §14.1 runs the Playwright journeys after each deployment to staging. Staging needs AWS accounts, which don't exist yet. Meanwhile `./dev up` starts the same parts staging will have, apart from AWS's managed services: PostgreSQL, Keycloak with the staff realm, and the server with the built staff web.

## Decision

- The check pipeline runs the journeys on every pull request: `./dev up` in the CI runner, then Playwright against the server, signing in through Keycloak as the demo staff, with axe on each screen.
- They also run in the staging pipeline once staging exists, as the guide says.
- Local containers start with the first feature that needs them. MinIO and Gotenberg, in guide §4's list, are not in `tools/dev/compose.yaml` yet, because nothing stores files or renders PDFs.

## Consequences

- A broken journey fails the pull request, before anything merges or deploys.
- The check takes a few minutes longer.
- The journeys can't catch what differs between the local stack and AWS. The staging run covers that later.

**If accepted:** update guide §14.1 and §4.
