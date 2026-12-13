# Lab OS

Multi-tenant SaaS LIS for Indian pathology labs.
Plan: docs/plan.md · How to build: docs/implementation-guide.md
Decisions: docs/adr/ · Module specs: implementation guide §22 (docs/modules/ from Phase 1)
Requirements: docs/requirements/

The plan wins over the ADRs, the ADRs over the guide, the guide over the module briefs, and all of
them over the code. When two disagree, fix the lower one in the same change, or propose an ADR.

## Hard rules
- No patient data in code, tests, fixtures, logs or prompts. Use libs/testkit.
- Every tenant table has tenant_id and a row-level security policy. Never bypass it.
- A module uses only its own schema; other modules only via their API or events.
- Use cases: permission check, audit event, idempotent creates, problem details.
- No AI/ML in the product. Automation is deterministic rules the lab configures.
- Clinical logic (formulas, ranges, rules) needs a source and pathologist approval.
- State rules live in rule-packs, never in code.
- Never weaken a check to make a build pass: tests, row-level security, permissions, lint rules
  and the supply-chain policy in pnpm-workspace.yaml stay on unless the owner decides otherwise.

## Commands
./dev up · ./gradlew check · pnpm check:web · pnpm lint:contracts · ./dev e2e

Gradle needs JDK 25: `JAVA_HOME` must point at it.

## Adding a feature
Copy the structure of "register a patient" in the identity module, layer by layer:
- Requirements: docs/requirements/iden.yaml
- Contract: contracts/openapi/identity/identity.yaml (generates the server interfaces and the client)
- Migrations: server/src/main/resources/db/migration/identity/
- Server: server/src/main/kotlin/com/labos/identity/ (web → app → domain, db; events/ for what others hear)
- Server tests: server/src/test/kotlin/com/labos/identity/ (`@Verifies("REQ-…")` on each)
- Staff web: web/apps/staff-web/src/features/patients/, strings in web/packages/i18n/src/locales/
- Journeys: web/e2e/tests/front-desk.spec.ts (`[REQ-…]` in each title)

Then work through the review checklist in implementation guide §23.3.
