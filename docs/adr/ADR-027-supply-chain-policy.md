# ADR-027: Dependencies are a week old, from the registry, and scanned as shipped

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** adds to implementation guide §8.7 and §14.1

## Context

Compromised releases of popular packages are usually found and pulled within days. The guide's checklist already asks for allowed licences and no known vulnerabilities in every new dependency (guide §23.3), and the check pipeline scans SBOMs with OSV-Scanner (guide §14.1).

## Decision

- **pnpm** (`pnpm-workspace.yaml`):
  - installs only releases at least seven days old (`minimumReleaseAge`);
  - takes transitive dependencies only from the registry (`blockExoticSubdeps`);
  - refuses a release whose publishing is less trustworthy than its earlier versions (`trustPolicy: no-downgrade`).
- **The SBOMs**, one each for the server, Lab Connect's agent and its signing helper, list the runtime classpath only, which is what ships, not the build tools or test libraries. CI scans all three.
- **Pinning:** CI actions are pinned to commit SHAs, and scanners and base images to digests.
- **The image** applies the OS's security updates when it is built, because the base image can lag them. CI builds it once, and every environment runs that digest.

## Consequences

- A new release can't be used for a week, even to fix a bug. An urgent security fix needs a reviewed `minimumReleaseAgeExclude` entry for that version alone, removed once it is a week old.
- Vulnerability findings refer to what runs in production, so none is dismissed as "only a build tool".
- Pins need regular updating. Choosing an update bot (Renovate or Dependabot), with a matching cooldown, is still open.
