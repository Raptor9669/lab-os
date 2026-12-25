# Lab OS — Implementation Guide

> **Status:** v1.0 · **Date:** 25 Oct 2026 · Companion to `docs/plan.md` (v1.4). Change it through ADRs, like the plan.
>
> `docs/plan.md` says what to build and why. This guide says how: the conventions every module follows, the order to build things in, and a brief for each module. It is written for you and for the AI coding tools you use, so its rules are concrete enough to check, and most are checked automatically in CI. Everything up to the pilot go-live in Jan 2028 is covered in full; later phases are outlines, expanded at each phase gate.

## Contents

**Part A: Foundations**
1. [How to use this guide](#1-how-to-use-this-guide)
2. [Decisions this guide adds](#2-decisions-this-guide-adds)
3. [Repository layout](#3-repository-layout)
4. [Local development](#4-local-development)
5. [Backend conventions](#5-backend-conventions)
6. [Database conventions](#6-database-conventions)
7. [API conventions](#7-api-conventions)
8. [Security and access](#8-security-and-access)
9. [Web apps](#9-web-apps)
10. [Reports: templates, rendering, signing and verification](#10-reports-templates-rendering-signing-and-verification)
11. [Lab Connect](#11-lab-connect)
12. [Integrations](#12-integrations)
13. [Testing and validation as code](#13-testing-and-validation-as-code)
14. [CI/CD and releases](#14-cicd-and-releases)
15. [Infrastructure on AWS](#15-infrastructure-on-aws)
16. [Observability and operations](#16-observability-and-operations)

**Part B: Build sequence**

17. [Start the slow items first](#17-start-the-slow-items-first)
18. [Phase 0: Foundations](#18-phase-0-foundations)
19. [Phase 1a: Privacy kit](#19-phase-1a-privacy-kit)
20. [Phase 1: Core LIS](#20-phase-1-core-lis)
21. [Later phases](#21-later-phases)

**Part C: Module briefs**

22. [Module briefs](#22-module-briefs)

**Part D: Working solo with AI coding tools**

23. [Working with AI coding tools](#23-working-with-ai-coding-tools)

**Part E: Checklists**

24. [Checklists](#24-checklists)

[Glossary](#glossary) · [Change log](#change-log)

---

# Part A: Foundations

## 1. How to use this guide

- **Order of authority.** `docs/plan.md` (scope, compliance, architecture) comes first, then the ADRs (decisions), then this guide (conventions and build order), then the module briefs, then the code. When two disagree, the higher one wins, and you fix the lower one in the same change.
- **Must and should.** Rules are "must" unless they say "should". Each "must" has an automated check, named next to it, or a line on the review checklist (§23.3).
- **Code examples are sketches.** They show the shape. Check names and options against the library versions you pin.
- **Versions.** Pin exact versions in `gradle/libs.versions.toml` and the web `package.json` files. This guide names only major lines: Java 25 (LTS), Kotlin 2, Spring Boot 4, Spring Modulith 2, PostgreSQL 18, React 19. Take patch releases monthly and minor releases within three months, each after a full validation run. Java stays on LTS releases only (plan §12.2 rule 8).
- **Keep it current.** Update the guide in the same change as the code it describes. Once the repository exists, move it to `docs/implementation-guide.md`, the plan to `docs/plan.md`, and the module briefs (§22) to `docs/modules/`.

## 2. Decisions this guide adds

`docs/plan.md` already fixes the stack and the architecture. These are the implementation decisions on top of it, each recorded as an ADR in Phase 0. ADR-001 to ADR-008 are the ones plan §15 lists; ADR-009 to ADR-015 are new. An ADR is a short note: context, decision, consequences, status and date.

| # | Decision | Why | ADR |
|---|---|---|---|
| 1 | Host on AWS: Mumbai (`ap-south-1`) primary, Hyderabad (`ap-south-2`) for disaster recovery, using ECS on Fargate, RDS for PostgreSQL, S3 with Object Lock and KMS | Everything the plan needs is a managed service there, and the app, Keycloak and the PDF renderer all run the same way. This answers plan §14 question 6 | 009 |
| 2 | One database schema per module, with no foreign keys between modules except to tenant, site and user | The database enforces the same boundaries Spring Modulith checks in code, and a module can later become its own service | 002 |
| 3 | The application generates UUIDv7 IDs; people see separate short numbers | Lab Connect and the Android app can create records offline, and staff read and write short numbers | 010 |
| 4 | Tenancy fails closed: row-level security on every tenant table, the tenant set in every transaction, and a CI check | A forgotten filter returns nothing instead of another lab's data | 005 |
| 5 | Gapless bill numbers per site and financial year; reserved blocks of sample IDs per site | GST needs consecutive numbers, and pre-printed downtime labels never collide | 010 |
| 6 | Audit events are sealed into a hash chain per tenant by a background job, with daily anchors in write-once storage | Hashing never slows the front desk, and deleting one tenant never breaks another's chain | 011 |
| 7 | Keys per tenant; deleting a tenant's data means destroying its keys | Object Lock blocks deleting signed reports before their retention ends | 005 |
| 8 | Contract-first OpenAPI, with generated Kotlin interfaces and TypeScript client, a breaking-change check, `Idempotency-Key` on creates and RFC 9457 errors | Plan §12.2 rule 3; retries and double-clicks never duplicate a bill | 012 |
| 9 | Keycloak Organizations as tenants; broad roles in Keycloak, permissions and purpose in our policy layer; server-side sessions; fast user switching with a PIN | Shared front-desk PCs, and no tokens in the browser | 015 |
| 10 | Labs configure our tested report templates rather than editing HTML. Thymeleaf renders the HTML and Gotenberg (Chromium) makes the PDF | ISO 15189 validation of report layouts stays manageable | 013 |
| 11 | Split signing: EU DSS on the server, the DSC token in the signing helper, timestamps from an Indian CA | The private key never leaves the token, and one PIN covers a batch | 007 |
| 12 | The browser never talks to Lab Connect; print and sign commands go through the cloud | Browsers restrict websites from reaching local devices, and every command is audited | 003 |
| 13 | Analyzer drivers in layers, with the test-code mapping in the cloud | Many new analyzer models need configuration, not code | 003 |
| 14 | Each lab is the merchant for its payments and the sender of its messages, with its own WhatsApp account and DLT registration | Keeps us outside RBI's payment-aggregator licensing, and under TRAI's rules the lab is the registered sender | 014 |
| 15 | Public patient pages are rendered on the server | Fast on low-end phones, and no tokens in the browser | 013 |
| 16 | Spring MVC on virtual threads; no reactive stack | Simpler code, and blocking JDBC and jOOQ fit it | 001 |
| 17 | The server serves the web apps itself; no CDN | Same origin as the API (no CORS), and all traffic ends in Mumbai | 009 |

## 3. Repository layout

One Git repository:

```
lab-os/
├── CLAUDE.md                   # rules for AI coding tools (§23.1)
├── docs/
│   ├── plan.md                 # plan_1.md, moved here
│   ├── implementation-guide.md
│   ├── adr/                    # ADR-001-…, ADR-002-…
│   ├── modules/                # one brief per module (§22)
│   ├── requirements/           # requirement registry (§13.1)
│   └── runbooks/               # §16.3
├── contracts/
│   ├── openapi/                # staff API, a folder per module
│   ├── fhir/                   # NRCeS package pin, examples
│   ├── lab-connect/            # agent protocol schemas
│   └── events/                 # external events (Phase 3)
├── rulepacks/                  # state rule-packs (§5.7)
├── catalog/base/               # India base catalogue data
├── server/                     # the modular monolith
├── libs/
│   ├── shared/                 # Kotlin Multiplatform models
│   ├── astm/                   # ASTM framing and records
│   ├── hl7/                    # HL7 v2 helpers on HAPI
│   └── testkit/                # synthetic data (§13.4)
├── lab-connect/                # agent, helper, installers (§11)
├── web/                        # pnpm workspace (§9)
├── android/                    # phlebotomist app (Phase 2)
├── infra/                      # OpenTofu (§15)
├── tools/
│   ├── dev/                    # compose file, seeds, ./dev (§4)
│   ├── replay/                 # analyzer recordings (§11.6)
│   ├── performance/            # Gatling load tests, run on demand (§13.2)
│   └── validation-report/      # traceability matrix and validation pack (§13.5)
├── build-logic/                # Gradle convention plugins
└── .github/workflows/          # CI/CD (§14)
```

- **Package root.** `com.labos` is a placeholder; use your company's reversed domain. Avoid an `in.` prefix even with an Indian domain, because `in` is a Kotlin keyword.
- **The server is one Gradle project.** Its modules are packages that Spring Modulith checks (§5.1). Code that Lab Connect or the Android app also uses lives in `libs/` as separate Gradle projects.
- **Gradle:** Kotlin DSL, a version catalog, convention plugins in `build-logic/`, and the configuration cache on.
- **Web:** a pnpm workspace on the current Node LTS, with TypeScript in strict mode.

## 4. Local development

- **Tools:** JDK 25 (Temurin), Docker (Docker Desktop, OrbStack or Colima on a Mac), Node LTS with pnpm, and IntelliJ IDEA. Android Studio from Phase 2.
- **One command.** `./dev up` starts the containers in `tools/dev/compose.yaml`, runs the migrations and loads the demo tenant. `./dev reset` starts again from empty.

| Container | Stands in for |
|---|---|
| PostgreSQL 18 with `pg_trgm` | RDS |
| Keycloak in dev mode, with the realms from `infra/keycloak/` | Keycloak on ECS |
| Gotenberg, from our image with Noto fonts | The PDF renderer |
| Mailpit | SES (it catches all email) |

- **Write-once files** go to local folders under `tools/dev/.state/` whose files are never overwritten, not to a container: signed reports, and the audit anchors. MinIO no longer publishes container images, so S3 with Object Lock arrives with the AWS infrastructure (ADR-048).

- **Fakes by default.** The `dev` profile swaps in fake adapters for WhatsApp, SMS, payments and eSign (§12.1), a local signing PKI with its own time-stamping authority (ADR-048), and a local key service for KMS. Integration tests that need real HTTP behaviour use WireMock.
- **The demo tenant** is "Demo Diagnostics": two sites, a subset of the catalogue (three tests with placeholder ranges, their walk-in prices and two referring doctors), one user per role, and 500 synthetic patients with orders from `libs/testkit` (§13.4).
- **Running:** the server from the IDE with the `dev` profile, and the staff web with `pnpm dev`, which proxies `/api` to the server.
- **Analyzers on your desk.** `tools/replay` plays a recorded analyzer session into a locally running Lab Connect, over TCP or over a virtual serial pair (socat on macOS and Linux, com0com on Windows).
- **No real patient data on a development machine, ever.** Production data stays in production; everything else uses synthetic data.

## 5. Backend conventions

### 5.1 Module structure

Each module is a direct sub-package of `com.labos`. Spring Modulith treats a module's base package as its public API, and everything in its sub-packages as internal.

```
com.labos.billing/
├── BillingApi.kt      # interface other modules may call
├── BillView.kt        # types other modules may use
├── ModuleMetadata.kt  # @PackageInfo, @ApplicationModule
├── events/            # published events (@NamedInterface)
│   └── BillIssued.kt
└── internal/          # hidden from other modules
    ├── domain/        # entities, state machines, rules
    ├── app/           # use cases; BillingApi implementation
    ├── web/           # controllers (generated interfaces)
    └── db/            # jOOQ repositories and classes
```

- `ApplicationModules.of(LabOsApplication::class.java).verify()` runs in CI. It fails the build on a dependency cycle or on any access to another module's internals.
- Kotlin has no `package-info` files, so module annotations go on a class annotated with Spring Modulith's `@PackageInfo`, like `ModuleMetadata.kt` above.
- Each module lists its allowed dependencies, matching the map in §22.1.
- When a lower module needs something from a higher one, the lower module defines an interface and the higher one implements it. For example, `platform` defines `Entitlements` and `saas` implements it, so `platform` never depends on `saas`.

### 5.2 Layers inside a module

- `web` calls `app`, `app` calls `domain` and `db`. The domain has no Spring or jOOQ imports; an ArchUnit rule checks this.
- Controllers are thin: they map the request to a command, call one use case and map the result.
- Use cases are the transaction boundary. `@Transactional` goes there and nowhere else. Queries use `@Transactional(readOnly = true)`, so the tenant context applies to them too (§6.3).
- Other modules call a module's API interface or listen to its events. They never touch its tables.

### 5.3 Kotlin style

- **Typed IDs:** `@JvmInline value class PatientId(val value: UUID)`. Never pass a bare UUID across a module boundary.
- **Immutability:** data classes and `val`s; no `!!` (a detekt rule); no `lateinit` in the domain.
- **State machines:** an enum for the status and one transition function that checks the allowed moves. An illegal move throws `IllegalTransition`. Every status change records who made it, when, where and on which device (plan §3.2).
- **Errors:** a broken business rule throws a subclass of `BusinessRuleViolation` with a stable code, which becomes a problem-details response (§7.2). Anything unexpected is an ordinary exception and returns a 500 with no internal detail.
- **Time:** inject `java.time.Clock`; never call `Instant.now()` directly (a detekt rule).
- **Numbers:** money is a `Paise` value class over `Long`. Result values are `BigDecimal`, keeping the scale they were reported with, and never `Double`.
- **Wiring:** constructor injection only, and configuration through `@ConfigurationProperties` classes under `labos.<module>`.
- **Lint:** ktlint and detekt run in CI, and warnings fail the build.

### 5.4 Events

- Publish with `ApplicationEventPublisher` inside the use case's transaction. Spring Modulith's JDBC event publication registry stores each event in that same transaction, which makes it our outbox, and it redelivers to any listener that didn't finish: at the next start, and every minute while the server runs, for deliveries that failed or have been under way for more than ten minutes. A delivery still unfinished a day after its event was published is abandoned: it stays in the publication table, and every run logs how many there are as an error, for a person to act on.
- Deliveries given up on are listed in the ops console by lab, event and listener, for our team to deliver again once the cause is fixed (`UndeliveredEvents`, ADR-150).
- Every event implements `TenantEvent`, which carries `eventId` (UUIDv7), `tenantId` and `occurredAt`. Names are in the past tense (`SampleAccepted`). Payloads carry IDs and the minimum else needed, never patient details, so the shared publication table holds no patient data.
- Listen with our own `@TenantEventListener` annotation, which combines `@Async` and `@TransactionalEventListener`. It runs after the publishing transaction commits. An aspect sets the tenant from the event, and the listener then calls a use case, which opens its own transaction.
- Don't use Spring Modulith's `@ApplicationModuleListener` for tenant data. It opens a transaction before your code runs, so the tenant would be set too late and every query would return nothing (§6.3).
- Listeners must be idempotent, because an event can arrive more than once. Record the `eventId`s already handled, or make the change safe to repeat.
- Events that leave the system (webhooks, Phase 3) get a versioned JSON Schema in `contracts/events/` and a CloudEvents envelope.

### 5.5 Jobs

- db-scheduler, which is backed by PostgreSQL and safe to run on several servers at once, runs recurring and one-off jobs: audit sealing, TAT alarms, delivery retries, retention and the daily anchors.
- A job that works across tenants loops over them, setting each tenant before starting that tenant's transaction.

### 5.6 Runtime

- Spring MVC on virtual threads (`spring.threads.virtual.enabled=true`). No WebFlux or coroutines on the server. jOOQ over JDBC, with HikariCP.
- The current tenant lives in a `TenantContext`, a `ScopedValue` (final in Java 25). The security filter sets it for requests, and `TenantContext.runAs(tenantId) { ... }` sets it in jobs and listeners.
- One container image. Spring profiles choose the role: `server` now, and `site` for the edge server later (plan §6.3).

### 5.7 Compliance configuration: rule-packs and test flags

- **Rule-packs** are versioned YAML files in `rulepacks/<id>/<version>.yaml`. The server reads them strictly when it starts, and the test suite runs the same reader in CI: an unknown or missing field, a path that doesn't match, a pack without sources, or an inconsistent set stops it (ADR-045). Each version is recorded in `platform.rule_pack_version` with a hash of its content. A published version is never edited: a change is a new version, reviewed in a PR and recorded in an ADR (plan §4.8), and the server won't start if a recorded version changed or went missing.
- A site follows the newest version of its state's pack, or of the national pack where its state has none; each site will point to its own version once the ops console moves sites between versions (ADR-045). Code asks `RulePacks.forSite(siteId)`, never for a state name (plan §12.2 rule 7).
- A pack carries only the fields something reads. Iteration 1.4 reads `establishmentRegistration` and `signatories`, which maps each postgraduate subject to the departments its holders sign for (ADR-047); the other fields below arrive with the features that use them.

```yaml
# rulepacks/in-hr/2027.1.yaml (illustrative)
id: in-hr
version: "2027.1"
extends: in-national/2027.1
establishmentRegistration:
  law: Clinical Establishments Act 2010
  label: "CE Registration No."
  showOn: [report, bill]
rateDisplay: required              # CE Rule 9(i)
priceRanges: none                  # Rule 9(ii) ranges not notified (plan §4.1)
wasteAuthority: HSPCB
noticeLanguages: [en, hi]
notifiableDiseases: state-list/hr/2027.1
signatories:                       # usually inherited from the national pack (ADR-047)
  subjects:
    pathology: [haematology, clinical_pathology, histopathology, cytopathology]
    microbiology: [microbiology]
    biochemistry: [biochemistry]
```

- **Test flags** (`pcpndt`, `hiv`, `notifiable`, `nablScope(site, validity)`, `consentForm`, `releasePolicy`) live on catalogue test versions (§22.9). Code reads them through `catalog` and never hard-codes them.

## 6. Database conventions

### 6.1 Schemas and migrations

- One PostgreSQL database, `labos`, with one schema per module (`platform`, `identity`, `billing` and so on). A module reads and writes only its own schema.
- Foreign keys stay inside a schema, except references to `platform.tenant`, `platform.site` and `platform.app_user`. Other cross-module references are plain UUID columns, which the writing module checks through the owning module's API.
- Reporting reads use views that a module publishes for the purpose, such as `billing.rpt_collection`. `analytics` reads only `rpt_*` views and its own tables. Each view is made `with (security_invoker = true)`, so row-level security applies to whoever reads it, and holds no patient's name, number or contact. jOOQ generates the views into `analytics`' internal package, not the owning module's (ADR-086).
- **jOOQ code generation** runs one execution per schema (the official jOOQ Gradle plugin supports several). Each writes its schema's classes into that module's `internal.db` package, so Spring Modulith also stops other modules from using them. Generation runs against a throwaway PostgreSQL container with the migrations applied.
- **Flyway migrations** live in `server/src/main/resources/db/migration/<module>/` and use timestamp versions, so two changes never collide: `V2026_11_16_1030__billing_create_bill.sql`.
- **Two database roles.** Migrations run as `labos_owner`, in a one-off task before each deployment. The app itself has Flyway turned off and connects as `labos_app`, which owns nothing. Row-level security is enabled, not forced, so the owner can migrate and backfill; in exchange the server checks its own role at start-up and refuses to run as a superuser, a role with BYPASSRLS, or the owner of a table with row-level security, so a wrong credential can't turn tenant isolation off unnoticed.
- **A third role only deletes.** `labos_retention` can't sign in and is the only role that may delete records whose period has ended. The retention engine switches to it for one transaction (ADR-115); `labos_app` doesn't inherit its rights.
- `labos_app` gets SELECT, INSERT and UPDATE by default, and DELETE only on tables where deleting is part of the design. That makes "no hard deletes" (§6.2) a database rule, not just a habit.
- **Changes without downtime** go expand, migrate, contract, across releases. Never rename or drop a column in the release that stops using it (§14.3).

### 6.2 Standard columns and types

| Column | Rule |
|---|---|
| `id uuid primary key` | UUIDv7 from the application (`Ids.new()`), never a database default |
| `tenant_id uuid not null` | On every tenant-scoped table (§6.3) |
| `site_id uuid` | When the record belongs to a site |
| `created_at`, `created_by`, `updated_at`, `updated_by` | Set by the repository base class |
| `version integer not null` | Optimistic locking; it becomes the ETag (§7.2) |
| `<event>_at`, `recorded_at`, `recorded_by`, `entry_mode` | Every clinical step stores when it happened and when it was entered. `entry_mode` is `live`, `back_entry`, `device` or `migrated` (plan §3.9) |
| `<name>_paise bigint` | Money, in whole paise |
| `value_numeric numeric`, `value_text text`, `value_as_reported text` | Results. `value_as_reported` keeps the exact text received, for LIS verification (plan §3.7) |
| `retention_class text`, `retain_until date` | On every record the retention engine manages (plan §4.7) |
| `<name>_enc bytea` | Values encrypted at field level (§6.5) |

- **Names:** snake_case, singular table names (`bill`, `bill_line`), `<entity>_id` for references, and `rpt_` for reporting views.
- **Time:** timestamps are always `timestamptz`, stored in UTC and shown in IST.
- **No hard deletes** on clinical or financial tables. Records change status instead, and only the retention engine deletes, under its own role.
- **Indexes** on tenant tables start with `tenant_id`.
- **Retention from day one.** Every record gets its retention class and date when it is created, although the first clinical periods won't end for years. The retention engine (ADR-115) counts what is past its period every night, and deletes only what is confirmed and not on hold, once deletion is turned on.

### 6.3 Tenancy with row-level security

- **Every transaction sets the tenant first.** A custom transaction manager, a subclass of Spring's `JdbcTransactionManager` that overrides `prepareTransactionalConnection`, runs `select set_config('app.tenant_id', ?, true)` with the value from `TenantContext`, or an empty string when there is none. The `true` makes the setting last only for that transaction, so a pooled connection never carries one request's tenant into the next.
- Each tenant table has this policy:

```sql
alter table billing.bill enable row level security;

create policy tenant_isolation on billing.bill
  using      (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
```

- **The `nullif` matters.** Once a pooled session has used the setting, an unset value reads as an empty string rather than NULL. With no tenant set, the comparison is NULL and no row matches, so a missing tenant returns nothing.
- **Only the owner bypasses it.** `labos_app` doesn't own the tables, so the policies apply to it. Table owners bypass row-level security, which is why only migrations run as `labos_owner`.
- **Global tables** have no `tenant_id`. They are the India base catalogue, code systems, plans, the tenant registry, and framework tables: Flyway history, Spring Modulith's event publications, db-scheduler and Spring Session. They are listed in `server/src/main/resources/db/global-tables.txt`.
- **CI check (`RlsCoverageTest`).** Every table with a `tenant_id` column must have row-level security enabled and a policy, and every table without one must be on the global list. Either failure breaks the build.
- **Cross-tenant work,** such as our ops console and usage metering, loops over tenants and sets each one in turn. No code path turns row-level security off.

### 6.4 Numbers people read

| Number | Format (example) | Rules |
|---|---|---|
| Patient ID | Per tenant: `P00012345` | Never the mobile number, and never reused |
| Visit number | Per site per day: `GGN1-271015-0042` | What the desk calls out and writes on paper forms |
| Sample ID (barcode) | 10 digits in Code 128: 9 from the site's block plus a check digit | The cloud reserves blocks of IDs for each site, plus a separate downtime block for pre-printed labels (plan §3.9). Confirm the maximum length and barcode types with the pilot's analyzers in Phase 0 |
| Bill number | Per site per financial year: `GGN1/2627/000123` | At most 16 characters, using only letters, digits, `-` and `/` (CGST Rule 49). No gaps. Cancelled bills keep their numbers. Paper bills during downtime use a separate pre-printed series for each site |
| Refund receipt | Its own series per site per financial year: `GGN1/2627/R00042` | The same rules as bills. Numbered when the refund is issued; a cancellation with nothing to give back gets none (ADR-055) |

Bill numbers come from a counter row that the bill's own transaction locks. Two bills can never get the same number, and a bill that rolls back leaves no gap:

```sql
update billing.bill_series
   set next_value = next_value + 1
 where tenant_id = :tenant and site_id = :site and financial_year = :fy
returning next_value - 1 as allotted;
```

### 6.5 Encryption, keys and deletion

- **Baseline:** RDS and S3 encryption with KMS.
- **A key per tenant:** one KMS key for each tenant, created as a multi-Region key with a replica in Hyderabad so that disaster recovery can decrypt.
- **Field-level encryption** of HIV, genetic and PCPNDT data (plan §6.5) uses Google Tink with a keyset per tenant. The keyset is stored encrypted under the tenant's KMS key and cached in memory for a few minutes. Encrypted columns are `bytea`. Each value's associated data names its tenant, table and row, so an encrypted value can't be moved to another row.
- **Files** in S3 use SSE-KMS with the tenant's key.
- **Tenant secrets,** such as payment-gateway keys and messaging credentials, are encrypted with the tenant's keyset and stored in the database (ADR-061). `TenantSecrets` in `platform` seals each one for its tenant, table and row. The key that wraps each keyset is named by each environment: a local file in development and tests, the tenant's KMS key in production.
- **Deleting a tenant** (plan §5.1):
  1. Deliver the export, and wait out the contract's notice period.
  2. Delete the tenant's rows, and its files that aren't under Object Lock.
  3. Schedule deletion of the tenant's KMS key and its replica. KMS waits 7 to 30 days before destroying a key.
  4. Once the key is gone, the signed reports that Object Lock still protects can never be read again. That is how they are deleted, and the deletion certificate says so.
  5. Backups age out at the end of their retention period (§15.3). The certificate gives that date too.

### 6.6 Audit chain

```sql
create table platform.audit_event (
  id           uuid primary key,        -- UUIDv7
  tenant_id    uuid not null,
  occurred_at  timestamptz not null,
  actor_type   text not null,           -- user, support, system, device
  actor_id     uuid,
  purpose      text,                    -- care, billing, support, ... (§8.4)
  action       text not null,           -- e.g. 'report.authorised', 'result.viewed'
  entity_type  text not null,
  entity_id    uuid,
  site_id      uuid,
  device_id    uuid,
  detail       jsonb not null,          -- IDs and hashes only, no clinical values
  seq          bigint,                  -- set when sealed
  prev_hash    bytea,
  hash         bytea
);
```

- **Recording.** Use cases call `AuditLog.record(...)` in the same transaction as the change. For important actions, a test asserts the event; for the rest, it is on the review checklist.
- **No clinical values.** `detail` can carry a SHA-256 of the changed record. That ties the record's content to the chain without copying clinical values into it.
- **Sealing.** A job takes each tenant's unsealed events in ID order and gives each the next `seq`. It sets `hash` to the SHA-256 of `prev_hash` followed by the event's canonical JSON (RFC 8785). Sealing runs every few seconds.
- **Append-only.** Triggers reject UPDATE, except setting the sealing columns once on an unsealed row. They reject DELETE, except by the retention job's own role.
- **Anchors.** Every day, each tenant's latest `seq` and `hash` are written to the audit-anchor bucket under Object Lock. A verifier (`./labos-audit verify`, also in the ops console) recomputes a tenant's chain against its anchors. The tenant export includes the chain, so a lab or an auditor can check it independently.
- **Views are audited too.** Opening a sensitive test's result writes `results.test-result.viewed`, and opening a sensitive report's results writes `reporting.report.viewed` (plan §6.5, ADR-079).

## 7. API conventions

### 7.1 Contracts first

- `contracts/openapi/` holds the staff API: a root file plus one folder per module (`paths.yaml`, `schemas.yaml`). Redocly CLI lints it and bundles it into one file.
- From the bundle, CI generates:
  - Kotlin server interfaces, using openapi-generator's `kotlin-spring` generator in interface-only mode, which the controllers implement
  - the TypeScript client with TanStack Query hooks (orval), in `web/packages/api-client`
- `oasdiff` compares the contract with the last release. A breaking change fails the build unless the PR is labelled `breaking-change` and carries a deprecation note.
- **Lint rules:** every operation has an `operationId`, an `x-permission` (for example `billing.bill.create`), problem-details error responses, and paging if it returns a list. A server test checks that each operation's runtime permission matches its `x-permission`.

### 7.2 Requests and responses

- **Paths and format:** `/api/v1/<module>/<resources>`, JSON with camelCase fields, timestamps in ISO 8601 with an offset, and money as integer paise (`amountPaise`).
- **Errors:** RFC 9457 problem details (`application/problem+json`) with a stable `code` such as `BILLING_CASH_LIMIT`, an English `title`, and an `i18nKey` that the UI translates. Never stack traces or SQL. A browser tab gets the problem as a page instead (ADR-161).
- **Status codes:**
  - 400: invalid input
  - 401: not signed in; 403: not permitted
  - 404: not found, and also for another tenant's resources, so their existence never leaks
  - 409: a state conflict, or a request with the same idempotency key still in progress
  - 412: a stale ETag
  - 422: a business rule broken, or an idempotency key reused with a different body
  - 429: rate limited
- **Idempotency:** every POST that creates something requires an `Idempotency-Key` header, a UUID from the client. The server stores the key, a hash of the request and the response for 72 hours, in the same transaction as the work. The same key with the same body returns the stored response.
- **Concurrency:** responses carry an `ETag` (the row version), updates require `If-Match`, and a mismatch returns 412.
- **Lists:** cursor paging (`?limit=50&cursor=…` returns `{ items, nextCursor }`), ordered by ID unless stated. IDs are UUIDv7, so that is creation order.
- **Tracing:** every response carries `X-Request-Id`, and logs and traces use it.

### 7.3 Versioning and compatibility

- The staff web is built into the server image (§9.1), so the two always deploy together, and `/api/v1` can change within the rules above.
- Clients installed separately must keep working one server version back and one forward. That covers Lab Connect, whose protocol is versioned on its own (§11.3), and the Android app.
- The public API (`/public/v1`, Phase 3) and the FHIR endpoints (`/fhir/R4`) follow published deprecation windows (plan §12.2 rule 3).

### 7.4 FHIR mapping

- `integration` maps internal records to FHIR R4 resources: Patient, Practitioner, Organization, Location, ServiceRequest, Specimen, Observation, DiagnosticReport, and DocumentReference for the signed PDF. Each module builds its own records' resources through it (`Fhir`).
- It is built in Phase 1, because the tenant export uses FHIR Bulk Data (NDJSON). ABDM in Phase 2 and the public API in Phase 3 reuse it.
- Phase 1 writes base R4 (ADR-091). With ABDM in Phase 2 it claims the NRCeS (ABDM) profiles, and CI validates the generated resources with the HAPI FHIR validator, against the NRCeS implementation guide pinned by version.

## 8. Security and access

### 8.1 Keycloak

- **Realms:**
  - `staff`: lab users of every tenant, with each tenant as a Keycloak Organization
  - `ops`: our own team, using passkeys (WebAuthn) or TOTP
  - `patient`: from Phase 3
- **MFA** is required for all staff, with TOTP or, where the PC supports them, passkeys.
- **Tokens** carry the user, the organization (tenant) and site memberships. Permissions aren't in tokens; the policy layer looks them up (§8.4).
- **Running it.** Keycloak runs as two tasks of the same container on ECS Fargate, with its own database. Since version 26.1 the nodes find each other through that database (JDBC-PING), so no extra network set-up is needed.
- **Configuration as code.** Realms, clients, flows and roles live in `infra/keycloak/`, and CI applies them with keycloak-config-cli.

### 8.2 Browser sessions

- **No tokens in the browser.** The server acts as a backend-for-frontend: it runs the sign-in (authorization code with PKCE), keeps the tokens itself, and gives the browser an HttpOnly, Secure, SameSite=Strict session cookie, plus a CSRF token for requests that change data.
- **Sessions** are stored in PostgreSQL (Spring Session JDBC), so any server task can serve any request.
- **Timeouts.** Shared PCs lock after 5 idle minutes, which each tenant can change. Everyone signs in fully at least once a shift, and a session lasts 12 hours at most.

### 8.3 Fast user switching on shared PCs

- The lab admin enrols each shared PC once, on the PC itself, which ties a device record to a long-lived cookie (ADR-060). The cookie names the lab and holds 128 random bits, of which only a hash is kept. It is HttpOnly, Secure and SameSite=Strict, lasts 400 days, and goes only to `/api/v1/platform/this-device`. Retiring the PC ends every shift on it.
- Each user signs in fully on that PC, with password and MFA, at the start of their shift, and sets a PIN for it. After that, switching back to them on that PC needs only their 6-digit PIN, until the shift ends: when that full sign-in's session would have ended (§8.2). A PIN is not one digit repeated, nor a run such as 123456. Only a session from a full sign-in sets one.
- *Switch user* signs out, Keycloak included, but keeps the shift; the PC then lists who is on shift there, by name only. *Sign out* ends the shift first.
- PINs are hashed with Argon2id (19 MiB, 2 passes, 1 lane). Five wrong attempts lock the PIN until the next full sign-in. Each try locks the shift's row, so tries never race, and every try is audited: a wrong one as the PC, a right one as the person.
- Every action records the real user, so the audit trail and the evidence of who signed stay individual. A PIN starts a new session, under a new ID, for the same person with the same permissions. Signing a report still needs the signatory's DSC PIN or eSign OTP.

### 8.4 Policy layer

- **Permissions** are named `<module>.<resource>.<action>`, for example `results.result.validate`, `reporting.report.authorise` and `results.result.view-sensitive`. A sensitive test's values need the module's `view-sensitive` permission besides its `view` (ADR-079).
- **Roles** are sets of permissions. Standard roles ship with the product: front desk, phlebotomist, technologist, signatory, quality manager, accounts and lab admin. Enterprise tenants can define their own (plan §5.3).
- **Checks.** Each use case calls `policy.require(permission, resource, purpose)`, and anything not allowed is denied. Conditions cover site membership, department, the sensitive-test flags (plan §4.8) and the purpose of access.
- **Roles held.** `policy.roles(site)` gives the standard roles the current user holds at a site, from the same grants every check reads, for rules set per role such as discount limits (ADR-053).
- **Purposes:** `care`, `billing`, `quality`, `statutory`, `support`, `legal` and `patient-request`.
- **Break-glass.** Someone without access to a restricted record can open it by giving a written reason. Access is to one record for one hour, to see and not to copy. It is audited, and queued for another lab admin or the quality manager to review (ADR-116).
- **Bulk exports** need the lab admin's approval, and each file is watermarked with who exported it and when (plan §6.5).
- **Enforced in the build.** Every controller method carries `@Requires(permission)`, and an ArchUnit test fails the build if one is missing.

### 8.5 Support sessions

- One of our ops users requests access to one tenant, giving the scope (read-only or configuration), a reason, and a duration of at most 4 hours. Phase 1 offers the read-only scope; the configuration scope follows once each configuration use case records a support actor (ADR-089).
- The lab admin approves it in the staff web. While the session is active it shows on the lab's admin page, and every action, and everything looked at (ADR-138), is audited with `actor_type = support`.
- The operator enters the lab through a single-use entry link to the staff web, which runs as the support actor until the session ends; every request checks the session first (ADR-089).
- There is no standing access. Outside a session, ops sees only tenant metadata: plan, usage and Lab Connect status.

### 8.6 Keeping patient data out of tooling

- No patient data in logs, traces, metric labels, error messages, analytics events or AI-tool prompts. Log IDs, not values.
- The database driver leaves PostgreSQL's DETAIL line, which repeats a row's values, out of exception messages (`logServerErrorDetail: false`).
- A Logback filter masks phone numbers, email addresses and 12-digit numbers, as a safety net.
- **Canary test.** The synthetic data includes marker names and numbers, and integration tests fail if any of them appears in the captured logs.

### 8.7 Application security baseline

- **Headers:** a strict Content-Security-Policy with no inline scripts, HSTS, and `frame-ancestors 'none'`.
- **Rate limits:** AWS WAF in front of every public endpoint, plus limits in the app (Bucket4j) on OTPs, date-of-birth checks and report links. The app counts by the address the load balancer saw: it reads `X-Forwarded-For` only from the subnets in `LABOS_TRUSTED_PROXIES`, and never `X-Forwarded-Host` (ADR-107).
- **Licences:** Apache-2.0, MIT, BSD, EPL, MPL and LGPL are fine. No GPL or AGPL libraries in the server or Lab Connect. That rules out iText, for example; EU DSS signs PDFs through its PDFBox module.
- **Secrets:** AWS Secrets Manager and Parameter Store. gitleaks runs in CI, and images contain no secrets.

## 9. Web apps

### 9.1 Apps and packages

| Path | What it is | Who uses it |
|---|---|---|
| `web/apps/staff-web` | The LIS: desk, samples, results, reports, quality and admin | Lab staff |
| `web/apps/ops-console` | Tenants, plans, support sessions, Lab Connect devices, failed deliveries | Our team, at `ops.<domain>` |
| `web/apps/portal-web` (Phase 2) | Collection centres, B2B clients and doctors | Partners |
| `web/packages/ui` | The design system | — |
| `web/packages/api-client` | The generated client and hooks | — |
| `web/packages/i18n` | Message catalogues in English and Hindi | — |

- **Served by the server.** The built apps go into the server image, and the server serves them. That puts them on the same origin as the API, so there is no CORS and the session cookie is first-party.
- **Public patient pages** (the report link, verification and consent self-service) are HTML rendered on the server with Thymeleaf, with a little JavaScript where it helps. They load fast on low-end phones and slow networks, and keep no tokens in the browser.

### 9.2 Stack

- React 19 and TypeScript in strict mode, built with Vite
- TanStack Router, Query and Table
- React Hook Form with Zod
- react-i18next
- shadcn/ui components (Radix primitives with Tailwind)
- Recharts for Levey-Jennings charts
- Vitest with Testing Library, and Playwright for end-to-end tests

### 9.3 Front-desk rules

- Every desk flow works from the keyboard alone. Shortcuts are shown on screen and avoid keys the browser reserves.
- Barcode scanners type like keyboards. A global listener treats a burst of keystrokes less than about 30 ms apart, ending in Enter, as a scan, and opens that sample wherever the focus is.
- **Scan to screen in under 500 ms** (plan §6.6). The lookup endpoint answers in under 150 ms at the 95th percentile, with small payloads.
- **Indian formats:** `en-IN` digit grouping (1,00,000), DD-MM-YYYY dates, and 12- or 24-hour time as each tenant prefers.
- **Translation from the first screen.** Every string goes through i18n, and a person reviews the Hindi (plan §11).
- **Accessibility.** Patient-facing pages meet WCAG 2.1 AA, checked with axe in Playwright. Staff screens use the same components.

### 9.4 Entitlements in the UI

The UI reads the tenant's entitlements once per session and hides or marks features outside the plan. The server enforces them anyway, and no code checks a plan's name (plan §7.3).

### 9.5 Rules every screen follows

- **One outcome at a time.** What was done is said with `useOutcome` (`@labos/api-client/outcomes`), which clears it when anything else is sent. Where several actions share a problem's place, `latestProblem` shows the last one's.
- **Another record starts afresh.** The router remounts a screen when the record in its address changes, so nothing typed for one patient, test or report carries over to the next.
- **A change makes what was read before it stale.** The query client marks it so; the next screen reads it again.
- **A problem names the item it concerns** by its place in the request, as `items[0]`; the server keeps the order a list was sent in, and the screen names the item.

## 10. Reports: templates, rendering, signing and verification

### 10.1 Pipeline

```
validated results → render model (JSON) → Thymeleaf template → HTML
  → Gotenberg (Chromium) → PDF → EU DSS prepares the signature
  → the signing helper signs on the DSC token
  → EU DSS embeds the signature and timestamps (PAdES-B-LTA)
  → SHA-256 → S3 under Object Lock → report version "Authorised"
```

### 10.2 Templates

- **Configured, not edited.** We ship a template for each report type (general, haematology, microbiology and so on). Labs configure them without touching HTML: logo, letterhead mode (no header or footer, with set margins for pre-printed stationery, plan §3.8), one of two typefaces, the side the signature block and the NABL symbol print on, and a line for the foot of every page (ADR-155). A sample shows the result. No field can be hidden yet: each one is required, or left out when empty.
- **Traceable.** Each report version records the template ID, the template version and a hash of the lab's configuration, so any report can be reproduced and explained later. A template's version goes up whenever what it prints changes: the general template is at version 17, which names the reference lab that did a test sent out (ADR-066), marks an abnormal answer A and prints a narrative across the row with its line breaks (ADR-067), marks a critical value LL or HH (ADR-068), says an amended report is one, which version it replaces and why (ADR-073), shows the patient's earlier results beside each test's when the lab asks (ADR-075), says an interim report is one, with the tests to follow, and which interim a report replaces (ADR-076), prints a copy for the lab's pre-printed letterhead (ADR-077), lays tests out by department when the lab asks (ADR-078), names what each signatory signs for (ADR-106), and prints a panel's tests together under its heading (ADR-113) and a count in its display unit (ADR-114), and says what each sample was, what the marks mean and the lab's comment on a test, with the patient and visit at the foot of every page of every copy (ADR-131), and names the tests an amendment withdrew (ADR-141), says what was wrong with a sample accepted with remarks (ADR-145), and prints the lab's logo, typeface and footer (ADR-155). The configuration hash is that of the lab's report settings, as canonical JSON (ADR-075).
- **No logic in templates.** The render model is built once, with every value already formatted. Templates only loop and branch over it.
- **Content checks.** Tests check the render model against the content rules in plan §3.5 (ISO 15189:2022 §7.4):
  - the lab's registration and accreditation numbers
  - the patient's identifiers and the sample times
  - the method, unit and reference interval for each test
  - marks on tests outside the NABL scope, and the names of referral labs
  - the signatory's name, qualification and registration number
  - "Page x of y", "End of report" and the QR code
- **The fetal-sex block** (plan §4.4) is enforced in the render-model builder, in the API serialisers and in every export. A test pushes a PCPNDT-flagged test with a sex value through every output path and fails if the value appears anywhere.

### 10.3 Rendering

- Gotenberg runs as an internal service from our own image, with the Noto Sans and Noto Serif families for English and the Indian scripts built in.
- Headers and footers use Chromium's print templates, which supply "Page x of y" through `pageNumber` and `totalPages`. Images in them must be inline (base64).
- **Golden tests.** Fixture reports are rendered and compared with approved baselines, both as extracted text and as page images within a small tolerance. The fixtures cover English, a Hindi summary, a long multi-page report and letterhead mode.

### 10.4 Signing with a DSC token

1. **Registering a signatory.** The signatory pairs the signing helper with their account once, by entering a code it shows into the staff web (ADR-049). The helper reads the certificate from the token and offers it whenever it connects. The server checks that it chains to a licensed Indian CA (the CCA root certificates are the trust anchors), that it is valid and Class 3, and that the name matches the signatory registry. Then it stores the certificate.
2. **Choosing reports.** The signatory selects reports in the staff web and chooses "Authorise". The signatory engine checks each report (plan §11): the signatory is eligible for every test's department, their council registration is valid, the presence rule is met, and the report is complete. One of the signatory's helpers must be connected. Where the site's rule-pack has reports signed on site, a Lab Connect agent of that site must be connected from the helper's network address (ADR-049). A report with flagged results is signed only on its own, after review (plan §3.5).
3. **Preparing.** For each report, the server calls EU DSS `getDataToSign` with fixed parameters (the certificate and the signing time). It sends the batch of to-be-signed values, through the cloud, to the signatory's paired helper.
4. **Signing.** The helper opens a native window showing the number of reports, the signatory and a short checksum of the batch, which the staff web shows too. The helper first checks that every value is what a PDF's signature signs, for the certificate in the token, and declines the batch otherwise (ADR-108). The signatory enters the token PIN once. The helper signs each value on the token over PKCS#11 (the JDK's SunPKCS11, ADR-049) and returns the signatures with the certificate, or declines the batch with the reason.
5. **Embedding.** The server checks that the certificate is the registered one, then calls `signDocument` with exactly the same document and parameters. It adds an RFC 3161 timestamp from the licensed CA's time-stamping service, then extends the signature to PAdES-B-LTA by adding revocation data and an archive timestamp.
6. **Storing.** The server computes the SHA-256, stores the PDF under Object Lock with the record's retention period, marks the version Authorised and publishes `ReportAuthorised`.

- **Targets** (plan §6.6): one report in under 5 s, and 100 in under 2 minutes, besides the token's own time. A batch's reports are rendered a few at a time (`labos.reporting.renderer.concurrency`, 4 by default), and their timestamps requested 8 at a time. `SignBatchSpeedTest` checks both targets with our renderer and the local PKI (REQ-REPT-020); the licensed CA's time-stamping service and a real token are measured at the pilot.
- **Tokens.** The tokens common in India, such as ePass2003, ProxKey, mToken and HYP2003, each ship their own PKCS#11 library. The helper is to keep a list of library locations for each token type and detect which one is plugged in; until those locations are collected, the library is set when the helper is installed (`lab-connect-signer token --library <path>`, ADR-049).
- **The PIN** stays in the helper's memory for the batch only. It is never written to disk and never sent anywhere.
- **In CI,** SoftHSM2 with a test CA stands in for a DSC token.

### 10.5 Aadhaar eSign

- Only if a signatory needs it (plan §14 question 5). It goes through a licensed eSign provider, with us as the application service provider.
- The server sends the document digest, the signatory authenticates with an OTP on the provider's page, and the server embeds the returned signature the same way as a DSC signature.
- Batches follow the provider's limits, which is one reason the plan keeps eSign for signatories who sign few reports.

### 10.6 Verification and patient access

- **Hashes.** Each report version stores the SHA-256 of its signed PDF.
- **The QR code** links to `verify.<domain>/r/<reference>`, where the reference is the lab's ID and the version's ID as 43 base64url characters, so the page sets the lab before it reads (ADR-048). The page needs no sign-in, sets no cookie and is rate-limited. It shows the lab, the report time, the patient's initials with age and sex, the test names, the signatory and the status: Valid, Amended, Superseded or Voided.
- **Checking a file.** Visitors can drop the PDF onto the verification page. The browser hashes it and compares the result, so the file is never uploaded. The page explains that only the original file matches, and that a copy an app has re-saved won't.
- **Evidence.** The lab admin draws a signed version's data for a certificate under §63 of the Bharatiya Sakshya Adhiniyam, 2023: its hash at signing and as computed again from storage, the signatory's certificate, and the report's audit events. It is data for the certificate, not the certificate (ADR-118).
- **Patient links** (`<patient pages>/d/<token>`) use a random 256-bit token, not the report ID, and only the token's hash is stored. Each delivery has its own. Links expire at the end of the day a period each tenant sets has passed, 30 days by default, 1 to 90 (ADR-050).
- **Opening a link** needs the date of birth, or an OTP sent by the delivery's channel for patients registered with an age only. The doctor's copy, which the desk sends the referring doctor at the patient's asking and never for a sensitive test, opens only with an OTP sent to the doctor (ADR-080). Five failures in a row lock the link for an hour, and the third lock since the link last opened closes it for good, so the lab sends the report again: fifteen guesses at most, not five an hour for as long as the link lives. The desk can withdraw a link, one sent to a wrong number, say: it opens nothing from then on, and an amended report no longer follows it. A passed check opens the report for 15 minutes, carried in the page's forms because patient pages set no cookie (ADR-031, ADR-050).
- **Amendments.** A signatory reopens a signed report with a reason, sending back to the bench the tests whose values were wrong. The next version signed says which version it replaces and why. The old version's page says "Superseded" and links to the new one, everyone who received the old version is sent the new one, and an old link opens the current version (plan §3.5, ADR-073). An amendment can also withdraw a test, be signed as an interim, or be called off when it changed nothing (ADR-141).
- **Comments.** A signatory writes a comment on one patient's report before it is signed. Nothing suggests it, and once a test is validated after it was saved, it is saved again or removed before the report is signed (ADR-157).
- **Results on the page.** A lab may have a patient's link show the signed results too, each drawn against the lab's range, without saying what they mean; never a sensitive test's (ADR-158).
- **Voiding.** A signatory voids a signed report that should never have been, with a reason only staff see. Its links stop opening at once, and the verification page says it is voided (ADR-141).
- **Reports to give.** Each signed or voided version opens a `handover` for the patient, and for each doctor who had an earlier one, saying why it hasn't gone. It closes when a link is sent, a print comes out, or staff record that they gave it or told the person (REQ-REPT-030, ADR-142). A report goes on its own when what held it ends.
- **Quiet hours.** A lab may set hours in which a routine report doesn't go out on its own; it goes when they end. An urgent visit's report, and one the desk sends, never waits (ADR-151).
- **Marked copies.** A version no longer in force is viewed and printed from a copy marked as replaced or voided. The signed file stays as it was, for evidence (ADR-151).

### 10.7 Labels

Labels are rendered in the cloud as printer commands (ZPL or TSPL) from each tenant's label template, using Thymeleaf's text mode. Lab Connect passes them to the printer unchanged. Each tube gets its own label, showing its tube type and at least two patient identifiers (plan §3.3).

## 11. Lab Connect

### 11.1 Two programs, one installer

| Program | Runs as | Does |
|---|---|---|
| Agent | A Windows service or systemd unit, started at boot | Analyzers, printers, the buffer and the order cache |
| Signing helper | A tray app in the signed-in user's session, with a Swing window (ADR-049) | DSC signing, with a native PIN prompt |

- The helper has to run in the user's session, because a Windows service can't show windows and often can't reach USB tokens.
- A signatory can install the helper on its own, on a laptop (plan §6.4).

### 11.2 Connection to the cloud

- **Outbound only.** The agent opens one WebSocket over TLS to `connect.<domain>` on port 443, because lab firewalls often allow nothing else. A dedicated load balancer checks each device's certificate against our device CA (mutual TLS).
- **Trusting the certificate.** The load balancer passes the certificate details to the server in headers. The server trusts those headers only on the port behind that load balancer, so they can't be forged through the public one. The device's address comes from `X-Forwarded-For` by the same rule as every request's (ADR-107).
- **Enrolment:**
  1. The lab admin creates a one-time code in the staff web, valid for 30 minutes.
  2. The installer asks for the code.
  3. The agent makes its key pair locally and sends a certificate request with the code, over the public endpoint.
  4. It gets back a 90-day certificate, which it then renews by itself.
- **The private key** stays in the operating system's key store: the Windows certificate store, or on Linux a file only the service user can read.
- **Revocation.** The lab admin can revoke a device in the staff web, and the server refuses that certificate from then on.
- **The device CA** keeps its signing key in AWS KMS. The server issues certificates with Bouncy Castle, signing through KMS.
- **Heartbeats** go every 30 s. The cloud marks a device offline after 90 s, and emails the address the lab admin set for the site if an agent stays offline for 10 minutes during the site's working hours (ADR-121).

### 11.3 Protocol

- Messages are JSON with an `id` (UUIDv7), `type`, `v` (the schema version), `sentAt` and `payload`. The schemas live in `contracts/lab-connect/`.
- Delivery is at-least-once in both directions, with acknowledgements. Receivers drop duplicate IDs; the server keeps an inbox table for each device.
- The protocol version is agreed when connecting, and the server supports both the current and the previous version (plan §12.2 rule 6).
- **Message types:**
  - cloud to agent: order-cache updates, print jobs (a label's printer commands, or a report's PDF; ADR-082), configuration and update notices
  - agent to cloud: results, QC results, raw frames, print status and health
  - between the helper and the cloud: sign requests and signatures

### 11.4 Buffer and order cache

- **The buffer** is SQLite on disk. Each payload is encrypted with a Tink key that the operating system protects (DPAPI on Windows; elsewhere a file only the agent's user can read, ADR-122). It holds at least 72 hours of results (plan §6.6), and each message is deleted once the cloud acknowledges it. One the cloud refuses is set aside, never deleted; `lab-connect refused` lists them.
- **The order cache.** The cloud pushes each analyzer's pending orders as samples are accepted. The agent answers every host query from this cache, which keeps answers inside the analyzer's timeouts and keeps working offline.
- **Unknown samples.** Results for samples the cloud doesn't know yet, because they were registered on paper during downtime, wait in an "unmatched" queue in the cloud. They attach automatically when back-entry registers the pre-printed sample ID and the bench accepts the sample: `instruments` matches them again as the import would, as the system, and a result that still doesn't match stays in the queue (ADR-092). Values withdrawn from a test because they were another sample's return to it, and never attach by themselves (ADR-144).
- **Dropped work.** A cancelled test or a rejected sample is taken out of each analyzer's entry (ADR-144).

### 11.5 Driver framework

| Layer | Examples | Lives in |
|---|---|---|
| Transport | RS-232 (jSerialComm); TCP as client or server | Agent |
| Framing | ASTM E1381 / CLSI LIS01-A2 (ENQ/ACK, frames, checksums, EOT); HL7 MLLP | Agent |
| Message | ASTM E1394 / CLSI LIS02-A2 records (H, P, O, R, C, Q, L); HL7 v2 results (ORU, OUL) through HAPI (ADR-125) | Agent, using the shared `libs/astm` and `libs/hl7` |
| Dialect | For each analyzer model: which fields hold the sample ID, test code and flags; the query style; quirks | Agent, as configuration |
| Test mapping | Analyzer test code to catalogue test, unit and decimal places | Cloud, for each tenant |

- **Raw frames.** The agent forwards each raw frame along with the parsed result. Raw frames are kept, encrypted, so LIS verification can compare what the analyzer sent with what Lab OS stored and printed (plan §3.7, plan §4.3).
- **Serial settings** (baud rate, parity, data bits, stop bits, flow control) are configuration for each analyzer (ADR-124).
- **HL7 messages** are kept before they are acknowledged. One cut short is kept but not read, because MLLP has no checksum. An analyzer that follows IHE's LAW profile (`ihe-law`) asks for a sample's tests and is told them on a second connection, to its own port for orders (ADR-134). Other queries are rejected until a model whose manual defines one is added.
- **A new analyzer model** needs a dialect file, a replay recording and its golden output. Write code only for real protocol quirks.

### 11.6 Record and replay

- **The Phase 0 capture kit** is a passive RS-232 tap cable with two USB-serial adapters, one for each direction. For TCP analyzers, use a mirrored switch port or tcpdump. The agent's capture mode stores timestamped bytes in both directions.
- **The corpus.** Each recording and its expected parsed output (golden JSON) go into `tools/replay/corpus/<make>-<model>/`. CI replays every recording whenever a driver changes (plan §12.2 rule 5).
- **Real captures contain patient data.** Before a recording enters the repository, a scrubber replaces names and IDs with synthetic ones, and you check the result.

### 11.7 Printing

- Label printers take raw ZPL or TSPL over TCP port 9100, or through a raw Windows print queue.
- For reports, the lab admin adds a report printer by the name of a print queue on the agent's PC, and optionally a tray. The cloud sends the PDF as a `print.document` job, and the agent prints it with PDFBox through the operating system's print service (ADR-082). A job carries at most 760,000 bytes of PDF, so each message stays under 1 MiB.
- Install printers for the whole machine, because a Windows service can't see printers that were added for one user only.

### 11.8 Packaging and updates

- **Installers.** jpackage builds installers with a bundled Java runtime; on Windows it needs the WiX Toolset on the build runner. WinSW runs the agent as a Windows service.
- **Code signing.** Installers and updates are code-signed. Keep the code-signing certificate in a CA's cloud signing service, so CI can sign without a USB token.
- **Updates:**
  - A small separate updater downloads signed bundles and checks the Ed25519 signature against a key built into the agent.
  - It installs the update, and rolls back if the agent doesn't reconnect within 2 minutes.
  - Rollouts go in stages: the pilot lab, then 10% of devices, then the rest (plan §12.4).

## 12. Integrations

### 12.1 One pattern for every outside service

- **Ports and adapters.** Each service sits behind a port interface in `integration`: `Messaging`, `Payments`, `ESign`, `Timestamps`, and later `Abdm`. Each provider gets an adapter, and every port has a fake adapter for development and tests.
- **After commit.** Outbound calls run from listeners and jobs after the transaction commits, never inside a user's transaction. The one exception is creating a payment request at the desk, which runs synchronously with an idempotency key.
- **Inbound webhooks.** Verify the provider's signature, store the raw payload (encrypted) in an inbox keyed on the provider's event ID, reply at once, then process it in the background.
- **Retries.** Failed calls retry with exponential backoff. After the last retry, the item goes to a dead-letter list in the ops console: for messages, those that failed for good, without recipients or values (ADR-090).
- **Sub-processors.** Every provider is on the sub-processor list, with where it stores data (plan §4.2). Choose providers on data stored in India, API quality, support and price.

### 12.2 WhatsApp

- Each lab sends from its own WhatsApp Business account and number. It connects them through our provider's embedded sign-up, with us acting as the technology provider.
- Messages use each lab's approved utility templates ("Your report from {lab} is ready: {link}"). They never carry a PDF, only a secure link (plan §11).
- Delivery statuses (sent, delivered, read, failed) update the delivery record. Sent and failed come from the outbox (ADR-050); delivered and read come with the provider's webhooks.

### 12.3 SMS

- Each lab registers on a DLT platform as the principal entity, with its sender headers and message templates, and names our SMS provider in its delivery chain.
- Only whitelisted URLs may appear in SMS (plan §4.5), so our link domain is whitelisted in each lab's templates.
- OTP templates are registered separately from report notices.

### 12.4 Email

Amazon SES in Mumbai. The Solo and Lab plans send from our domain under the lab's name. Chain and Enterprise can send from their own domain, with DKIM set up during onboarding.

### 12.5 Payments

- **The lab is the merchant.** It connects its own payment-gateway account, and its API keys are stored encrypted with the tenant's keys. Money goes straight to the lab; Lab OS never holds it.
- **At the desk,** a dynamic UPI QR for the exact amount is shown on screen and can be printed. The gateway's webhook marks the bill paid (ADR-062): it arrives at `/webhooks/payments/<reference>`, is verified by the gateway's signature and taken once, and billing records the payment as received by whoever made the QR. A bill has at most one QR waiting, and takes no other payment or refund meanwhile. Gateway UPI goes to the lab's bank account, so the day-end close doesn't count it. Until the pilot chooses its gateway, a simulator stands in, in development and tests only.
- **Manual UPI.** Many small labs already show a static UPI QR, so the desk can also record a UPI payment by hand with its reference number, as it can a card on the lab's own machine or a bank transfer (ADR-120). The day-end close reconciles all but bank transfers, which the lab checks against its bank statement.
- **Payers.** A company or scheme pays many bills with one transfer or cheque, less the tax it deducts. Accounts record it once, with each bill's share; a cheque pays its bills only when it clears (ADR-136).
- **Cash.** Receipts of ₹2 lakh or more are blocked (plan §4.5). The limit counts cash from one person in a day, for one transaction, or for one event. Confirm the current section of the Income-tax Act 2025 with the chartered accountant.

### 12.6 eSign and time-stamping

In Phase 0, choose one licensed CA's time-stamping service, and one licensed eSign provider if a signatory needs it. A test time-stamping service is fine for the Phase 0 spike.

### 12.7 Later integrations

- **ABDM HIP (Phase 2)** reuses the FHIR mapping (§7.4). After the sandbox, decide between NHA's ABDM wrapper (a Spring Boot app, plan §7.1) and implementing the flows ourselves.
- **Tally, Ni-kshay and IDSP/IHIP (Phase 2), and NHCX (Phase 3):** confirm each interface, whether an API or a file upload, at the start of its phase.

## 13. Testing and validation as code

### 13.1 Requirement registry

Requirements live in `docs/requirements/<area>.yaml`, one entry each:

```yaml
- id: REQ-BILL-012
  title: Bill numbers are consecutive per site and financial year
  statement: >
    Each site issues bill numbers from its own series, unique within a
    financial year, at most 16 characters, with no gaps. Cancelled bills
    keep their numbers.
  source: [plan §4.5, CGST Rule 49]
  risk: medium          # high = could harm a patient or break the law
  verify: automated     # automated | manual | inspection
```

- **Area codes** follow the modules: PLAT, SAAS, INTG, CONN, IDEN, CONS, CATL, PRIC, ORDR, BILL, SPEC, INST, QUAL, RSLT, REPT, ANLY and STAT. Cross-cutting requirements use SEC, PRIV, PERF and OPS.
- **Tests name the requirements they cover:** a JUnit or Kotest tag such as `REQ-BILL-012`, or `[REQ-BILL-012]` in a Playwright test title. A Playwright reporter writes the journeys' outcomes in the same form, with the commit they ran on, for the validation pack (ADR-095).
- **The traceability matrix.** `tools/validation-report` reads the registry and the test results and builds it. A high-risk requirement without a passing automated test fails the build. A manual one needs a recorded manual test run for the release.

### 13.2 Test layers

| Layer | Tool | Covers |
|---|---|---|
| Unit | Kotest, with property tests | Domain rules, state machines, calculations, Westgard rules, matching scores |
| Module | Spring Modulith `@ApplicationModuleTest` | One module with its events, other modules mocked |
| Database | Testcontainers (PostgreSQL 18) with the real migrations | Repositories, row-level security, constraints, gapless numbering under concurrent use |
| API | MockMvc against the generated interfaces | Status codes, problem details, permissions, idempotency, ETags |
| Tenant isolation | Our own probe | For every endpoint: create in tenant A, call as tenant B, expect 404. Plus the coverage check in §6.3 |
| Contracts | Redocly, oasdiff, the HAPI FHIR validator | OpenAPI rules, breaking changes, FHIR profiles |
| Drivers | The replay harness | Every recorded analyzer session against its golden output |
| Documents | Golden PDFs | Text and page images of fixture reports |
| End to end | Playwright | The critical journeys below, on staging |
| Performance | Gatling, in `tools/performance`, on demand against a running server (ADR-096) | Scan to screen and the morning peak; batch signing by hand with a real token |
| Security | ZAP baseline, Semgrep, Trivy | Every merge to main |

**Critical journeys** run on every staging deployment:
- register and bill a walk-in patient
- collect and accept a sample
- import a result through the analyzer simulator
- validate, authorise with the test signing helper, deliver the link and open it with a date of birth
- amend a report
- run the day-end close
- back-enter work done during downtime

### 13.3 Clinical logic

- **Sources and approval.** Formulas (eGFR, LDL, A/G ratio and others), reference ranges, critical limits, and delta and reflex rules are checked against their published sources. The pathologist adviser approves each one before release, and the approval is recorded on the requirement.
- **Reference cases.** Each formula has a table of inputs and expected outputs taken from its source. That table is its test.
- **AI tools** may draft this logic but never approve it (§23.4).

### 13.4 Synthetic data

- `libs/testkit` generates Indian test data: names in Latin and Indian scripts, single names, families sharing one mobile number, age-only birth dates, NCR pincodes, and realistic test mixes and result distributions.
- It is seeded and deterministic, so a failure can be reproduced. It includes the canary values for the log-leak test (§8.6).

### 13.5 Validation report for each release

- **Contents:**
  - the version and date
  - the changes, with their requirement IDs
  - the traceability matrix and the test results
  - open defects, with their risk
  - the changes that affect results or reports, which ship switched off (plan §12.4)
  - a sign-off page for each lab's quality manager
  - for a lab's go-live, the lab's own verification, each item naming where Lab OS keeps its record, and the pathologist's sign-off as well (ADR-095)
- **Building it.** `tools/validation-report` builds `validation-pack.html` from the registry, every layer's results including the journeys', the registry of the previous release, and `docs/validation/release.yaml` (the open defects and the changes that ship switched off). It refuses to build from a failing test, from no journey results, or from journeys that ran on another commit. Locally: run the journeys, then `./gradlew :tools:validation-report:validationPack -Prelease=<version> [-PpreviousRelease=<tag>] [-PgoLive=true]`.
- **Publishing.** In Phase 1, CI keeps each pack with its build, and the pilot's onboarding manager hands it over to be signed on paper (ADR-095). From Phase 2 it goes to the ops console, and to each tenant's quality manager in the staff web.

## 14. CI/CD and releases

### 14.1 Pipelines (GitHub Actions)

| Pipeline | Runs on | Steps |
|---|---|---|
| Check | Every push and PR | Build; ktlint, detekt and ESLint; unit, module, database and API tests; Modulith verify; the row-level-security coverage check; OpenAPI lint and oasdiff; replay and golden-PDF tests; CycloneDX SBOMs (the Gradle plugin, and cdxgen for the web workspace) scanned with OSV-Scanner; Semgrep; gitleaks; the container build with a Trivy scan; the Playwright journeys; the validation pack from this commit's tests and journeys (ADR-095) |
| Staging | Merge to main | Push the image; run migrations; deploy to staging; smoke tests; the Playwright journeys; ZAP baseline; build the validation report |
| Release | Weekly tag | Promote the same image digest to production after manual approval; run expand migrations; rolling deployment; checks after the deployment; publish the release notes and validation report |
| Lab Connect | Monthly tag | Build and sign installers on Windows and Linux runners; staged rollout (§11.8) |
| Infrastructure | PRs that touch `infra/` | Post `tofu plan` on the PR; `tofu apply` after merge, with approval for production |

- **Trunk-based development:** short-lived branches, with every change going through a PR even though you work alone. That way CI always runs and the history stays readable.
- **Commit messages** follow Conventional Commits and include requirement IDs, for example `feat(billing): gapless bill numbers [REQ-BILL-012]`. Release notes are generated from them.
- **AWS access** for deployments uses GitHub's OIDC to assume roles. There are no long-lived AWS keys anywhere.
- **Urgent fixes** go through the same pipeline, the same day.

### 14.2 Feature flags

- **Entitlements and flags.** Entitlements decide which features a tenant's plan includes (plan §6.1 principle 12). Flags decide whether a feature that has been built is switched on.
- **Validated changes.** Changes that affect results or reports ship switched off for every tenant. Each lab's quality manager reviews the release's validation report and switches them on (plan §12.4). The switch is audited.
- **Deadlines.** Each such flag has a switch-on deadline, announced in the release notes. After it, the new behaviour becomes the default and the flag is deleted.

### 14.3 Database migrations in releases

- Expand migrations, which add tables and columns, run before the new code. Contract migrations, which remove things, ship at least one release later.
- CI runs each migration against the previous release's schema, loaded with synthetic data.

## 15. Infrastructure on AWS

### 15.1 Accounts and regions

- **Accounts.** AWS Organizations with separate accounts: management (billing only), staging, production, and a log archive that holds CloudTrail and AWS Config from every account under Object Lock.
- **Regions.** Mumbai (`ap-south-1`) runs everything, and Hyderabad (`ap-south-2`) is for disaster recovery. A service control policy denies every other region, apart from global services such as IAM and Route 53, so nothing gets created outside India by mistake.
- **People** sign in through IAM Identity Center with MFA. There are no IAM users with access keys.

### 15.2 Production layout

```
 Lab staff, patients, partners             Lab Connect agents and helpers
          │ HTTPS, port 443                          │ wss + mTLS, 443
 ┌────────▼─────────┐                      ┌─────────▼──────────┐
 │ WAF + public ALB │                      │ ALB, mutual TLS    │
 └────────┬─────────┘                      └─────────┬──────────┘
 ┌────────▼──────────────────────────────────────────▼──────────┐
 │ ECS on Fargate · private subnets · 2 zones · Mumbai          │
 │   labos-server ×2+   API, web apps, patient pages,           │
 │                      Lab Connect hub, jobs                   │
 │   keycloak ×2        gotenberg ×2 (internal only)            │
 └────────┬─────────────────────────────────────────────────────┘
          │
 RDS for PostgreSQL, Multi-AZ ──── read replica ────► Hyderabad
 S3, Object Lock on reports and audit anchors ── replication ──► Hyderabad
 KMS: a multi-Region key per tenant · Secrets Manager · SES · CloudWatch
```

### 15.3 Services

| Need | Service | Notes |
|---|---|---|
| Containers | ECS on Fargate | Server, Keycloak and Gotenberg, across two availability zones, autoscaling on CPU and requests. Gotenberg is reachable only inside the VPC (ECS Service Connect) |
| Database | RDS for PostgreSQL 18, Multi-AZ | Point-in-time recovery for 35 days; a cross-region read replica in Hyderabad; a separate database for Keycloak |
| Files | S3 | Object Lock (compliance mode) on the reports and audit-anchor buckets; SSE-KMS with tenant keys; replication to Hyderabad, where Object Lock applies too. The exports bucket has no Object Lock and an 8-day lifecycle rule (ADR-091) |
| Keys | KMS | One multi-Region key per tenant, the platform keys, and the device CA key |
| Backups | AWS Backup | A locked vault, so backups can't be deleted early. Daily backups kept 35 days and monthly ones 12 months, with copies in Hyderabad. A restore drill every quarter (plan §6.5) |
| Front door | ALB and AWS WAF | One public load balancer for the apps, the API and the patient pages, and one mutual-TLS load balancer for Lab Connect. Their subnets go in `LABOS_TRUSTED_PROXIES`, without which the server doesn't start (ADR-107) |
| Email | SES (Mumbai) | DKIM, and bounce and complaint handling |
| Secrets | Secrets Manager and Parameter Store | Database passwords rotated automatically |
| Monitoring | CloudWatch, with the AWS Distro for OpenTelemetry | §16 |
| Infrastructure as code | OpenTofu | `infra/modules/*` and `infra/envs/{staging,production,dr}`, with state in S3 and locking |

### 15.4 Disaster recovery

- **Data-loss limit** (RPO ≤ 5 min, plan §6.6). The RDS cross-region replica lags by seconds. S3 replication with Replication Time Control copies most objects within seconds, with a 15-minute guarantee. A report version whose PDF hadn't reached Hyderabad is flagged for re-signing.
- **Recovery time** (RTO ≤ 4 h). Promote the replica, apply the `dr` environment with OpenTofu (ECS services, load balancers and Keycloak), and switch DNS.
- **Lab Connect** devices reconnect to the same hostname by themselves, and keep buffering in the meantime.
- **Rehearsal.** Run a full failover once a year, on top of the quarterly restore drill. The restore drill (`docs/runbooks/restore-drill.md`) ends with the restore check, `com.labos.RestoreCheck`, which verifies every tenant's audit chain against its anchors and the tables' isolation, and measures the data lost (ADR-097). The downtime drill is `docs/runbooks/downtime-drill.md`.

### 15.5 Environments

| Environment | Purpose | Data |
|---|---|---|
| Local | Development | Synthetic |
| Staging | Every merge to main; demos; end-to-end tests | Synthetic only |
| Production | Every tenant. The pilot lab gets changes first, through flags | Real |
| DR | Standby in Hyderabad | Replicated from production |

### 15.6 Cost control

- Estimate costs with the AWS Pricing Calculator in Phase 0, and set AWS Budgets alerts in every account.
- Keep staging small, and scale it to zero outside working hours.
- Use VPC endpoints for S3, ECR, CloudWatch, KMS and Secrets Manager, to cut NAT gateway traffic.

## 16. Observability and operations

### 16.1 Telemetry

- **Collection.** The OpenTelemetry Java agent runs in the server. It sends traces, metrics and logs through the AWS Distro for OpenTelemetry collector to CloudWatch, all in Mumbai.
- **Logs** are JSON with `requestId`, `traceId`, `tenantId`, `siteId` and `userId`, and never patient data (§8.6).
- **Retention.** Application and access logs are kept for 13 months, which covers CERT-In's 180 days and DPDP's one year (plan §6.5). Audit events follow the retention schedule (plan §4.7).
- **Clocks.** The cloud side uses the Amazon Time Sync Service. In Phase 0, confirm with the CERT-In auditor that this meets the requirement to sync with NIC or NPL time (plan §6.5); where it doesn't, point at NIC or NPL servers. Lab Connect compares the PC's clock with the server's at every connection, flags drift over 30 seconds, and stamps analyzer messages with both times.

### 16.2 Alerts

| Alert | Fires when |
|---|---|
| API errors or latency | 5xx responses above 1% for 5 minutes, or the 95th percentile over target |
| Lab Connect offline | A device has been offline for over 10 minutes during the lab's working hours |
| Buffer growing | A device's oldest unsent message is over 15 minutes old while the device is online |
| Delivery failures | WhatsApp or SMS failures above normal, or items in the dead-letter list |
| Audit sealing lag | Unsealed events older than 5 minutes |
| Backups and replication | A failed backup, or replica lag over 1 minute |
| Security | WAF spikes, repeated failed sign-ins, or any break-glass use (the lab admin is told too) |

- TAT breaches alert the lab, not us.
- With one person on call, page only for things that hurt labs right now. Everything else goes into a daily summary.

### 16.3 Runbooks

Written in `docs/runbooks/` before the pilot goes live:
- a security incident or data breach: the first hour, CERT-In within 6 hours, telling the labs at once, and helping each lab with its 72-hour report to the Board (plan §6.5)
- restoring from backup, and failing over to Hyderabad; the quarterly restore and downtime drills (`restore-drill.md`, `downtime-drill.md`, ADR-097)
- Lab Connect: a device offline, a stuck buffer, driver errors, certificate problems
- report-signing failures: the token, the time-stamping service, revocation checks
- a messaging provider outage, and switching channel
- tenant onboarding and tenant exit
- the public status page and the incident message template (plan §5.6)

---

# Part B: Build sequence

## 17. Start the slow items first

These depend on other people, not on code, so start them early.

| Item | Why it takes time | Start by |
|---|---|---|
| AWS accounts, domain names and the email domain | Quick, but everything else waits for them | Nov 2026, first week |
| Analyzer inventory and traffic capture at the pilot (§11.6) | Needs time in the lab, the vendors' cooperation and interface manuals | Nov 2026 |
| SNOMED CT registration with NRCeS, and the LOINC licence notice | Paperwork | Nov 2026 |
| DSC signing spike with the pathologist's own token (§10.4) | Token libraries vary, and certificate chains and revocation checks need proving | Dec 2026 |
| Hindi rendering spike in Chromium (§10.3) | Fonts and shaping must work before any template is built | Dec 2026 |
| DLT registration for the pilot: entity, headers, templates and URL whitelisting (§12.3) | Telecom operators approve each step, and Phase 1a needs SMS OTPs | Dec 2026 |
| WhatsApp: our Meta business verification and technology-provider set-up, then the pilot's account and templates (§12.2) | Verification and template review | Dec 2026 |
| Code-signing certificate for Lab Connect (§11.8) | Organisation validation | Dec 2026 |
| Time-stamping service from a licensed CA (§12.6) | A commercial agreement | Jan 2027 |
| Payment-gateway account for the pilot (§12.5) | Merchant KYC | Apr 2027 |
| eSign provider, only if a signatory needs it (§10.5) | An application service provider agreement | Apr 2027 |
| CERT-In-empanelled auditor for the penetration test before go-live | Auditors book up months ahead | Book by Aug 2027, for Nov 2027 |
| ABDM sandbox, and HFR and HPR registration for the pilot | Needed for Phase 2 | Oct 2027 |

## 18. Phase 0: Foundations

Nov 2026 to Jan 2027 (plan §9.2). Coding takes about half your time; the rest goes to shadowing, the lawyer, catalogue mapping and the items in §17.

| Iteration | Build | Done when |
|---|---|---|
| 0.1 | The repository, Gradle and pnpm workspaces, the CI check pipeline, AWS accounts, the OpenTofu baseline for staging, ECS running the server and Keycloak, and the staff-web shell | You can sign in on staging, pick a tenant and see a page, and every merge deploys there. That meets a Phase 0 exit criterion early |
| 0.2 | `platform`: tenants, sites and users, sync with Keycloak Organizations, the tenant context, row-level security with its coverage test, audit events with sealing and anchors, problem details, idempotency, and the OpenAPI pipeline (Redocly, oasdiff, orval) | The cross-tenant probe and the coverage test pass, and the audit chain verifies |
| 0.3 | The `saas` entitlements skeleton; the policy layer (`@Requires`, permissions, purposes); server-side sessions with MFA; design-system basics, i18n and keyboard conventions; the synthetic data generator | A front-desk user and a technologist see different screens, and Hindi strings show in the UI |
| 0.4 | `catalog`: the base catalogue model, an import tool, and a mapping review screen for the pathologist. `identity`: the patient index with fuzzy search, built end to end as the reference feature | The pathologist reviews mappings in the tool, and registering a patient works and warns about likely duplicates |
| 0.5 | Spikes: Lab Connect enrolment, the mutual-TLS WebSocket and the buffer, replaying one ASTM session captured at the pilot; DSC split signing with a real token and a test time-stamping service; the Hindi golden test in Gotenberg; one label printed on the pilot's printer | Each spike works end to end, or there is a written decision on what changes |
| 0.6 | Hardening; a restore drill on staging; ADR-001 to ADR-015 written; the Phase 1a and Phase 1 backlogs, with requirement IDs and estimates | The Phase 0 exit criteria are met (plan §9.2) |

**The reference feature.** "Register a patient" touches every layer: the API contract, controller, use case, policy check, audit event, row-level security, jOOQ, an event, the UI form, i18n and a Playwright test. Every later feature copies its structure, and `CLAUDE.md` points to it (§23.1).

## 19. Phase 1a: Privacy kit

Feb to Apr 2027 (plan §9.3). This phase builds `consent` and the parts of `identity` that consent needs. It runs standalone for labs that keep their current LIS, which is the Comply plan.

| Iteration | Build | Done when |
|---|---|---|
| 1a.1 | Notices: versioned, itemised by purpose, in English and Hindi, with texts the lawyer has approved; publishing a notice for a tenant | A notice version can be published and shown |
| 1a.2 | Consent capture on a desk tablet, on the patient's own phone through a QR code, or on the web; an OTP check of the mobile number by DLT SMS or WhatsApp; a receipt to the patient | Consent is recorded for each purpose, with the notice version, channel and time |
| 1a.3 | Withdrawal that is as easy as consenting, through a link in every message or at the desk. Rights requests for access, correction, erasure, nomination and grievances, with identity checks and deadline timers | Each request type runs end to end |
| 1a.4 | The breach register and incident workflow, with notice templates for patients and the Board; records of processing generated from configuration | A tabletop drill runs on staging |
| 1a.5 | Comply mode: tenant set-up by us in the ops console, CSV import of patients, staff screens and a consent-coverage report | A second lab can be set up in a day |
| 1a.6 | Pilot go-live and fixes; more labs onboarded | The Release 1a exit criteria are met (plan §9.3) |

- **Carrying over.** Consent records link to `identity` patients. When a Comply lab later moves to the full LIS, its patients carry over without consenting again.
- **Erasure and retention.** An erasure request checks the retention schedule first. Records that another law requires are kept, and the patient is told why (plan §4.7).

## 20. Phase 1: Core LIS

May 2027 to Jan 2028 (plan §9.4).

### 20.1 A thin slice first (May–Jun 2027)

The slice is one walk-in patient and one CBC on one analyzer, signed and sent on WhatsApp. It runs on staging, with the pilot's real analyzer connected through Lab Connect. Each module gets just enough to carry this one case:

| Iteration | Build |
|---|---|
| 1.1 | `catalog` (CBC with LOINC codes and ranges), `pricing` (the walk-in rate), `orders` (the visit and its order items), and a minimal `billing` (Bill of Supply, cash and manual UPI, gapless numbers) |
| 1.2 | `specimen`: sample IDs from site blocks, labels printed through Lab Connect, collection and acceptance |
| 1.3 | `instruments`: the haematology driver from the replay corpus, host query and result import. `results`: ranges, flags and technical validation |
| 1.4 | `reporting`: the CBC template, rendering, the signatory-engine basics, DSC signing and QR verification. Then WhatsApp delivery and the patient report page |

Show the slice to the pilot's pathologist and front desk before the fever season starts (plan §3.8). Their feedback shapes the widening.

### 20.2 Widening (Jul–Nov 2027)

| Month | Build |
|---|---|
| Jul | Billing complete: rate cards, packages, discounts with approval, advances, dues, refunds, the cash cap, day-end close and receipts. The desk: prescription capture, referring doctors, patient merges and fast user switching (§8.3) |
| Aug | Samples complete: rejection and recollection, storage racks, aliquots and send-outs. Drivers for the pilot's other analyzers, to cover at least 90% of volume. Manual-entry screens for ESR, smears, urine, Widal and rapid cards |
| Sep | Results rules: versioned calculations, delta checks, critical values with the call log, reruns and dilutions. Reporting: every department's template, letterhead mode, amendments, cumulative and interim reports, holding for dues, and batch signing at target speed |
| Oct | Delivery complete: SMS, email, the doctor's copy, printing through Lab Connect, and the release policy for sensitive tests. Quality: IQC with Levey-Jennings charts and Westgard rules, the QC gate, NABL symbol control, the LIS verification report, TAT boards and basic MIS. SaaS basics: the ops console, support sessions and tenant export |
| Nov | The go-live kit: the downtime kit, back-entry, migration of the pilot's history, the parallel-run comparison tool and the validation pack. The penetration test and its fixes, performance tests, restore and downtime drills, and training videos in Hindi and English |

These months fall in the fever season (plan §3.8), when the pilot's staff are busiest, just when you need their feedback. Book their time early and keep sessions short.

### 20.3 Parallel run and go-live (Dec 2027–Jan 2028)

- **December:** a parallel run of at least 4 weeks. The comparison tool matches each sample's results, flags and report content between the old system and Lab OS, and lists every difference for someone to explain.
- **Exit criteria:** plan §9.4.
- **January 2028:** go live, then two weeks of hypercare at the lab.

### 20.4 Critical path

Everything waits on the chain from analyzer drivers to results to reporting and signing. If the drivers slip, manual entry can carry the parallel run, but the go-live criterion still needs at least 90% of volume through interfaces.

## 21. Later phases

Outlines only. Expand each one at its phase gate.

- **Phase 2 (2028):**
  - self-serve onboarding, and our own subscription billing through a subscription-billing service (plan §5.4)
  - `portal-web` for collection centres and B2B clients
  - `statutory`: Ni-kshay, IDSP/IHIP, the biomedical-waste monthly record and Form IV (its register came first, ADR-109), and the PCPNDT and HIV workflows
  - `logistics` and the phlebotomist Android app, using the shared Kotlin module, SQLDelight, offline sync and IDs generated on the phone
  - the full quality system, `inventory`, `microbiology`, `engagement`, `finance`, Tally and the Chain basics
  - ABDM M1/M2: the sandbox, then the security audit before production
- **Phase 3 (2029):**
  - public API v1 under `/public/v1`, contract first; the patient OAuth realm; webhooks with CloudEvents and HMAC signatures
  - Clinic-OS and Hospitals-OS as the first outside consumers
  - enterprise SSO and HIS/EMR integration (HL7 v2, FHIR)
  - `histopathology` and `molecular`
  - rule-based autoverification, after a CDSCO assessment (plan §4.5)
  - the edge server, with store-and-forward sync (plan §6.4)
  - Kafka, only if volume demands it
- **Phase 4 (2030):** dedicated databases and instances with routing by organisation, several legal entities, the data warehouse, `radiology`, the lab-branded patient app, and 24×7 on-call.

---

# Part C: Module briefs

## 22. Module briefs

### 22.1 Dependency map for Phases 0–1

Each module may depend only on the modules listed for it, and all of those sit above it in the table. Spring Modulith's `allowedDependencies` enforces this.

| Module | May depend on | Phase |
|---|---|---|
| `platform` | — | 0–1 |
| `saas` | platform | 0–1 |
| `integration` | platform | 1a–1 |
| `connect` | platform, integration (offline alerts, ADR-121) | 0–1 |
| `identity` | platform, integration (the FHIR mapping, ADR-091) | 0–1 |
| `consent` | platform, integration, identity | 1a |
| `catalog` | platform | 0–1 |
| `pricing` | platform, catalog | 1 |
| `orders` | platform, integration (the FHIR mapping, ADR-091), identity, consent (withdrawn testing, ADR-133), catalog, pricing | 1 |
| `billing` | platform, integration, identity, consent, pricing, orders | 1 |
| `specimen` | platform, integration, identity, consent, connect, catalog, orders | 1 |
| `instruments` | platform, connect, catalog, orders, specimen | 1 |
| `quality` | platform, catalog, instruments (and its events) | 1 |
| `results` | platform, integration, identity, catalog, orders, specimen, instruments, quality | 1 |
| `reporting` | platform, integration, connect, identity, consent, catalog, orders, billing, specimen, results, quality | 1 |
| `analytics` | platform, plus the events and `rpt_*` views of the others | 1 |
| `statutory` | platform | 1 (the waste register, ADR-109), 2 |

Listening to a module's events counts as depending on it. That is why `orders` doesn't listen to downstream events, and why `platform` uses interfaces that higher modules implement (§5.1).

`specimen` uses `identity` for the patient's name in Latin capitals on labels, and `results` only for the `Sex` type a visit's copy of the patient carries, which chooses the reference ranges (ADR-044); neither reads patients from `identity` otherwise.

### 22.2 Brief format

Every brief has the same parts:
- **Owns:** the main tables
- **Must always hold:** the rules that become high-risk requirements
- **Publishes** and **Listens to:** its events
- **API:** the main operations

In Phase 1 each brief moves to `docs/modules/<module>.md`, and grows with the module.

### 22.3 `platform` (PLAT)

**Purpose.** The shared base: tenants, organisations, sites, users and the staff registry; configuration and rule-packs; the audit chain; the policy layer; retention; files; notifications; idempotency keys and feature flags.

- **Owns:** `tenant`, `organisation`, `site` (state, address, registration number and GSTIN (ADR-135), rule-pack version once sites are moved between versions, bill-series prefix, sample-ID blocks), `app_user`, `staff_profile` (the name the council registers, postgraduate qualifications, and the council registration with its validity date (ADR-047)), `ncahp_registration` and `staff_training` (technologists' registrations and the training they do to keep them, ADR-117), `role`, `role_grant`, `device`, `shared_device` and `device_shift` (shared PCs and the PIN shifts on them, ADR-060), `tenant_keyset` (each tenant's Tink keyset, wrapped, ADR-061), `rule_pack_version`, `audit_event`, `legal_hold` and `retention_run` (ADR-115), `emergency_access` (ADR-116), `file_object`, `idempotency_key`, `feature_flag`
- **Must always hold:**
  - no request sees another tenant's rows (§6.3)
  - every tenant's audit chain verifies end to end (§6.6)
  - a record under legal hold is never deleted
  - behaviour that varies by state comes from the site's rule-pack version, never from code (§5.7)
- **Publishes:** `TenantCreated`, `SiteCreated`, `UserDeactivated`, `RulePackActivated`; `StaffRegistrationExpiring` comes with messages to staff (ADR-117)
- **API:** admin of tenants, sites and users; the staff registry (`StaffRegistry.profile`); the department vocabulary (`Department`); `RulePacks.forSite`; `AuditLog.record`; `AuditHistory.of`, a module's own records' audit events, each checked against its hash (ADR-118); `Policy.require`; the "Needs attention" list, worked out on each request (ADR-150); correcting a staff member's name (ADR-151); the undelivered events, for the ops console (ADR-150); `FileStore.store` and `FileStore.read`, write-once, kept until the retention schedule's `keptFor` for the record (S3 under Object Lock with the tenant's key; a local folder in development, ADR-048); `RetentionSchedule`; public pages with no sign-in (`PublicPageKind`, ADR-048)
- **Interfaces that higher modules implement:** `Entitlements` and `UsageMeter`, both implemented by `saas`; `AttentionSource`, by each module that knows of something waiting for staff to act on (ADR-150); `RetentionSource`, by each module whose records the retention engine deletes, `HeldPatients` by `identity` and `KeptReports` by `reporting` (ADR-115); `RestrictedRecords`, by `reporting` and `results` (ADR-116)
- **Compliance:** rule-packs (plan §4.8), the audit trail (plan §6.1 principle 8), the retention schedule (plan §4.7), and warnings from 90 days before a registration expires (plan §4.3, ADR-117)

### 22.4 `saas` (SAAS)

**Purpose.** Plans, entitlements and limits, usage metering, tenant set-up and exit, and support sessions.

- **Owns:** `plan`, `plan_version`, `tenant_subscription`, `entitlement_override`, `usage_counter` (visits a month, users, analyzer interfaces and so on), `support_session`, `tenant_export`
- **Must always hold:**
  - no code checks a plan's name; everything asks `Entitlements` for a feature or a limit
  - compliance features are never behind an entitlement (plan §5.2): each comes with the LIS feature it serves, and no override adds or removes one (ADR-146)
  - records made under a feature stay readable once the plan leaves it out: reading asks `Entitlements.requireReadable`, and everything else `require` (ADR-152)
  - exports always work, even after a downgrade (plan §5.2)
  - a support session needs the lab admin's approval, and ends on time (§8.5): a request lapses after 24 hours undecided, and a session ends at its start plus its duration, or sooner (ADR-089)
- **Publishes:** `PlanChanged`, `LimitReached`, `SupportSessionStarted`, `SupportSessionEnded`, `TenantExportReady`
- **API:** entitlement and limit checks (in-process); assigning plans, and giving add-ons and agreed limits with a reason, from the ops console (ADR-146); requesting and approving support sessions; the tenant export: FHIR Bulk Data NDJSON, CSV, the stored files and the audit chain, zipped in the exports bucket for 7 days, downloaded by the lab admin signed in; each module contributes its share as a `TenantExportPart` (ADR-091)
- **Compliance:** our duties as processor on support access and tenant exit (plan §4.2, plan §5.1)

### 22.5 `integration` (INTG)

**Purpose.** Adapters for outside services, the webhook inbox and the FHIR mapping (§12, §7.4).

- **Owns:** `provider_account` (each tenant's WhatsApp and SMS connections, with credentials encrypted), `payment_account` (the lab's payment gateway, one connected at a time, its secrets sealed with the tenant's keyset, ADR-061, ADR-062), `payment_request` (a UPI payment of an exact amount asked of it, once per caller's reference), `outbound_message` (whose messages that failed for good are the dead-letter list, ADR-090), `webhook_inbox` (each gateway event once per account)
- **Must always hold:**
  - no outbound call happens inside a user's transaction, except an idempotent payment request
  - every webhook is verified and processed at most once
  - every provider is on the sub-processor list
- **Publishes:** `MessageSent` and `MessageFailed` (ADR-050), `MessageDelivered` once providers' webhooks arrive, `PaymentConfirmed`
- **API:** the ports (`Messaging`, by SMS, WhatsApp or email (ADR-081), `Payments`, `ESign`, `Timestamps`), and `Fhir.toBundle(...)`

### 22.6 `connect` (CONN)

**Purpose.** The cloud side of Lab Connect: devices, enrolment, the channel, commands and updates (§11).

- **Owns:** `device` (tenant, site, agent or helper, certificate serial, status, version, last seen), `enrolment_code`, `device_inbox`, `print_job`, `device_message` (what other modules queue for a device, such as its analyzers and order-cache entries, with its status; ADR-043), `signing_helper` (a helper's signatory and name) and `pairing` (a helper's one-time code; ADR-049), `offline_alert_setting` (who hears of a site's offline devices, and its hours) and `device_offline_alert` (each alert sent; ADR-121), `release_cohort`
- **Must always hold:**
  - a revoked device can't connect
  - every command is acknowledged or retried
  - each message from a device is processed at most once
  - the current and previous protocol versions both work
- **Publishes:** `DeviceEnrolled`, `DeviceOffline`, `DeviceRevoked`, `DeviceMessageReceived`, `PrintJobPrinted` (a print job came out, ADR-098)
- **API:** enrol and revoke devices; `Printing.print(printer, commands)` for label printers and `Printing.printDocument(printer, pdf, copies)` for report printers (ADR-082); `DeviceMessages.queue(device, payload)`, and the `AnalyzerMessageReceiver` that `instruments` provides (ADR-043); pairing and revoking signing helpers, and `SigningHelpers` (the signatory's connected helper, presence evidence and sending a sign request) with the `SigningHelperReceiver` that `reporting` provides (ADR-049); device status for the staff web and the ops console

### 22.7 `identity` (IDEN)

**Purpose.** The patient master index.

- **Owns:** `patient`, `patient_link` (guardians and family), `patient_merge` (each duplicate merged into the record kept, why and by whom, and its undoing; the duplicate is marked, never deleted or rewritten; ADR-059), and `practitioner` (referring doctors: name, qualification, the register and state they are on, their registration number and HPR ID, and the mobile number the doctor's copy goes to; one registration is one practitioner; ADR-057, ADR-080). A patient record holds:
  - `patient_correction`: what the name, sex and birth date were before each correction, why, by whom and when. The desk corrects a record taken down wrong and other modules hear `PatientCorrected`, by ID; a merge needs the two records to agree on sex and birth date (ADR-103)
  - `patient_contact_change`: each mobile number or email address added, corrected or taken off, why and by whom (ADR-140)
  - the patient ID
  - the full name as entered, its script, and a normalised Latin form
  - sex
  - the birth date with its precision: `exact`, `year`, or estimated from an age in years, months or days, which gives the first and last day it may be (ADR-128)
  - contact numbers, each with its relationship to the patient; one taken off is marked with when, never deleted, and nothing reads it from then on (ADR-140)
  - the address with its pincode
  - the patient's own email address, optional, for reports by email (ADR-081)
  - an optional ABHA number and address, as the patient gives them and not yet verified with ABDM (ADR-119)
- **Matching:**
  - Names are normalised with ICU4J transliteration: any script to Latin, then to ASCII, in lower case.
  - Candidates come from trigram similarity (`pg_trgm`) within blocking keys: birth year within a tolerance, sex, and pincode or mobile number.
  - Candidates are scored with documented weights against thresholds each tenant can tune. The weights and thresholds are versioned configuration (plan §6.1 principle 10).
  - Nothing is merged automatically. The desk sees likely matches while registering. A supervisor (the lab admin) merges after seeing both records and can undo it, and both are audited. Searches by name or mobile number, and matches, leave merged records out; a search by patient ID finds one and shows the record kept.
- **Must always hold:**
  - the mobile number is never a key, and one number can belong to many patients
  - Aadhaar numbers are never stored, at most a masked number (plan §4.2)
  - every merge can be undone, exactly: other modules' records are never rewritten, and they read a person's records together through `Patients.records`
  - no merge chains: a merged record is never kept, and a record with merges is never merged
- **Publishes:** `PatientRegistered`, `PatientUpdated`, `PatientsMerged`, `PatientsUnmerged`, `PatientCorrected` (ADR-103), `PatientContactRemoved`, on which links sent to the number are withdrawn (ADR-140)
- **API:** register; search by name, mobile number, patient ID or ABHA; update; find matches; merge; unmerge; `Patients.records(id)` (the record kept and those merged into it); add practitioners and find them by name or registration number, correct their details, which visits already made don't take (ADR-148), give their mobile number, `Practitioners.referring(id)` for visits and `Practitioners.mobile(id)` for the doctor's copy

### 22.8 `consent` (CONS)

**Purpose.** DPDP notices, consent by purpose, withdrawal, rights requests, the breach register and records of processing.

- **Owns:** `notice`, `notice_version` (language, purposes, approval), `consent_record` (patient, purpose, notice version, channel, the times consent was given and withdrawn, evidence, and the parent or guardian who chose, if one did; ADR-132), `rights_request` (type, status, deadline, identity check, outcome), `breach_incident` (timeline, assessment, notifications), `processing_record`, `registration` (each patient registered, as heard from identity, for the consent-coverage report)
- **Purposes** come from the notice the lawyer approves (plan §4.2). Examples are testing and reporting, each delivery channel, reminders, ABDM sharing, and sharing with the future super app (plan §10). The delivery channels' codes are fixed, `report-by-whatsapp` and `report-by-sms`, because `reporting` looks them up (ADR-050).
- **Must always hold:**
  - consent is per purpose, and tied to the exact notice version shown
  - while a patient may be under 18, only a code to a parent's or guardian's number on their record confirms their choices, with that person's name (ADR-132)
  - withdrawing takes no more steps than giving
  - a withdrawal counts for the person: after a merge, a record's consent doesn't hold once another record of the same person withdrew the purpose later than it was given (ADR-059)
  - anything that needs consent checks it at the moment it acts; delivery, for example, checks channel consent before sending
  - rights-request deadlines are tracked and escalated
  - an incident's timeline shows the CERT-In 6-hour deadline and the Board deadlines (plan §6.5)
- **Publishes:** `ConsentGiven`, `ConsentWithdrawn`, `RightsRequestOpened`, `RightsRequestClosed`, `BreachRecorded`
- **Listens to:** `PatientRegistered`, to count registrations against consent. Patients imported from a lab's LIS are not registrations (ADR-036). `MessageSent` and `MessageFailed`, from `integration`: a breach's patient is told once the provider takes their message, and unreachable when it fails for good (ADR-034).
- **API:** capture at the desk, by QR code or on the web; `Consents.has(patient, purpose)`; the language the patient last read the notice in; withdraw; rights requests; the breach register; the consent-coverage report (registrations with consent, by day and channel, and who has none)

### 22.9 `catalog` (CATL)

**Purpose.** The India base catalogue and each tenant's catalogue.

- **Owns:**
  - global: `base_test` (LOINC code, UCUM unit, specimen type in SNOMED CT, typical methods)
  - for each tenant: `test` and `test_version` (effective-dated: name, department (ADR-047), method, units, decimals, the answer list or narrative of a parameter without a unit (ADR-067), TAT by priority, stability limits (hours from collection to receipt, at room temperature, 2–8 °C and frozen, with their source; ADR-111), tube type, when the sample is taken if it matters (ADR-130), patient preparation, the comment its reports print with its source (ADR-131), and why it was approved with ranges that leave someone out (ADR-129)), `panel` (a code, the heading its tests are reported under and 2 to 30 tests, without a price, kept by the lab admin by a package's rules; ADR-113), `package` (a code, a name and 2 to 30 tests in order, kept by the lab admin without pathologist approval, retired never deleted; ADR-052), `reference_range` (by sex, age band in days and, for women, pregnancy trimester (ADR-110); part of the version; each with an optional critical low and critical high, approved with the version, ADR-068), each calculated parameter's formula (arithmetic on the codes, in braces, of the version's other measured parameters, with its source; approved with the version, ADR-071), each parameter's delta rule (a largest change in its unit, as a percent or both, within 1 to 365 days, with its source; approved with the version, ADR-070), each parameter's reflex rules (up to five other tests its value calls for, when abnormal or past limits, each with its source; approved with the version, ADR-112)
  - the test flags (plan §4.8): `pcpndt`, `hiv`, `notifiable` with its disease code, `nablScope` for each site with validity dates, `consentForm` and `releasePolicy`. The first, `sensitive`, is on the test version: its reports never go out by WhatsApp or SMS on their own (ADR-050)
  - each parameter's display unit, such as lakhs/cumm, approved with the version; the conversions are a fixed list (plan §3.8, ADR-114)
  - each parameter's lowest and highest possible value, with their source, beyond every range and critical limit (ADR-160)
- **Must always hold:**
  - a change never alters a past result, because each result points to the versions it used (plan §3.4); a corrected range is a new version, and `results` lists the earlier results it changes (ADR-145)
  - a retired test can't be ordered or priced, nor can a package it is in, and it can be brought back (ADR-148)
  - a test version that has been used is never edited, only superseded
  - a version whose ranges leave out an age, a sex or a trimester says so, and is approved only with why that is right (ADR-129)
  - UCUM is the internal unit, and display conversions are exact and tested
- **Publishes:** `TestVersionActivated`, `RangeVersionActivated`
- **API:** catalogue admin; the mapping tool, which maps a lab's own test name to a base test with the pathologist's approval; packages and panels; lookups for `orders`, `pricing`, `results` and `reporting`
- **Data:** the base catalogue lives in `catalog/base/` as reviewed CSV files, loaded by a versioned import. LOINC's licence notice ships with the product.

### 22.10 `pricing` (PRIC)

**Purpose.** Rate cards and prices.

- **Owns:** `rate_card` (one walk-in card per lab, plus named cards of kind scheme for CGHS/ECHS, corporate, B2B or camp, each with a reference label the desk notes and a rule for tests it doesn't list; ADR-051; whether its payer settles later, ADR-136; and the client its bills are made out to: legal name, address and GSTIN, ADR-153; and how much that client may owe before the lab is told, ADR-156), `rate_card_item` (effective-dated prices; a named card's withdrawals are rows with no amount), `rate_card_package_price` (a package's prices on each card, by the same rules; ADR-052), `discount_rule` (the most each billing role may discount a visit on its own, as a percent of its total; a larger discount needs approval by someone whose limit covers it; ADR-053), `price_cap` (from the rule-pack, and empty until ranges are notified)
- **Must always hold:**
  - the price shown is the price billed: all-inclusive, with no drip pricing (plan §4.5)
  - a discount above a user's limit needs approval
  - each site's public rate list is always available (Clinical Establishments Rule 9(i))
- **API:** `Pricing.quote(tests, rateCard, packages)`, which returns lines in paise for the tests on their own and for each package, each marked when it is a walk-in price on a named card, and refuses a test chosen besides its package, a package that adds no test to those before it (ADR-148), or more than 50 tests counting each package's; `Pricing.card(id)` and `Pricing.cards()`; rate-card admin; each site's public rate list, from the walk-in card, with its packages; `DiscountLimits.ofCurrentUser(site)`, the highest limit of the roles the user holds at the site, and the admin's setting of each role's limit

### 22.11 `orders` (ORDR)

**Purpose.** Visits and test orders.

- **Owns:** `visit`, `visit_package` (each package ordered, at its price; ADR-052), `visit_panel` (each panel the visit has every test of, with its heading as it was; ADR-113), `order_item` (tests, with panels and packages expanded: a package's tests carry no amount and point to their package, and a panel's point to their panel), `prescription` (photos or PDFs of the slip, up to 5 a visit, each kept in write-once storage as long as the report; the record holds its type, size, SHA-256 and who attached it; ADR-058), `reference_lab` (the labs the lab sends tests to: a name used once among those in use, its city and NABL certificate number; retired, never deleted; ADR-066), `send_out` (one a test: the reference lab, the dispatch note, who sent it when, and once it comes back the reference lab's report in write-once storage as long as ours, with its type, size, SHA-256 and report number; ADR-066), `visit_back_entry` (for a visit registered on paper during an outage: when it really happened, at most 7 days before it was entered, the paper bill number, who entered it when, and the lab admin's review; ADR-092), `testing_withdrawal` (when the patient withdrew their consent to testing while the visit's tests were still to be done, and when they consented again; ADR-133). Sending a test out moves its item from In process to Sent out, and recording the report to Result received. A visit holds the patient, site, visit number, priority, the referring practitioner with their name and qualification as they were (ADR-057), the rate card it was priced on (kind, name, reference label and the reference the desk noted; none at the walk-in rate, ADR-051), and a snapshot of the patient at the visit: name, age, sex and pregnancy (yes or no, and its completed weeks when known; ADR-110).
- **Also owns:** `visit_move` (each move to the right patient, with its reason; ADR-141) and `rate_card_correction` (each rate card a visit was priced on before, its total, and why it was corrected; ADR-153)
- **Order item status** (plan §3.2): Ordered → In process → Resulted → Technically validated → Authorised → Released → Delivered. The side paths are Cancelled, and Sent out → Result received.
- **Status changes.** Downstream modules move an item's status through `OrderItems`, inside their own transaction. `orders` doesn't listen to their events, because that would create a dependency cycle. `specimen` moves it to In process as the sample is accepted; `results` to Resulted once every parameter has a value, to Technically validated, and back to Resulted when an amendment reopens the test; `reporting` to Authorised as a version is signed, Released as the signed report is queued for delivery or printed, and Delivered as a delivery is sent. Each move names the statuses it leads from, in one table in the domain, and leaves any other item where it is (ADR-098).
- **Must always hold:**
  - a visit's row keeps the patient's details as taken down that day and is never changed; when the patient's record is corrected, the visit gets a `visit_patient_correction`, the details it goes by from then on, and `VisitPatientCorrected` tells the modules that keep their own copy (ADR-103)
  - the patient snapshot is fixed at the visit, with the first and last day the patient may be born (ADR-128), and ranges and the report use it
  - a resulted item can't be cancelled without a recorded reason and approval, and one a signed report carries only by that report's amendment (ADR-100, ADR-141)
  - a visit moves to another patient, or is priced again on another card, only while no bill of it stands, which `billing` says through `VisitMoveCheck` and `VisitRepriceCheck`; a move also waits for a signed report to be voided (ADR-141, ADR-153)
  - a test is at one reference lab at a time; one that comes back undone is In process again, and its dispatch is kept (ADR-143)
  - other modules see only a visit's tests still to be done: `Visits` leaves out the cancelled ones
  - a test goes back to Ordered when the accepted sample carrying it is rejected, unless one of the sample's tests is sent out, validated or on a signed report, which refuses the rejection (ADR-102)
  - the referring doctor is recorded only for report copies and analytics, and there are no commissions (plan §4.3)
  - a prescription's type comes from its bytes, never from what the browser says, and it is never changed or removed
  - a withdrawn consent to testing marks the visit and cancels nothing on its own (ADR-133)
- **Publishes:** `VisitCreated`, `OrderItemsCancelled` (ADR-100), `OrderItemsAdded` (ADR-112), `VisitPatientCorrected` (ADR-103), `VisitMoved` (ADR-141)
- **Listens to:** `PatientCorrected`, for the visits that keep a copy of the patient (ADR-103); `ConsentGiven` and `ConsentWithdrawn`, for the visits whose patient withdrew their consent to testing (ADR-133)
- **API:** create a visit with its items (idempotent), or back-enter one done on paper during an outage, which takes today's number, prices and bill (`orders.visit.back-enter`); cancel a visit's tests with a reason (`orders.visit.cancel-tests`; one with all its values also needs `orders.visit.cancel-resulted-tests`; one a signed report carries is refused; ADR-100), each kept in `item_cancellation`; move it to the right patient (`orders.visit.move`; ADR-141), or correct its rate card (ADR-153); a test is added by making another visit, except an approved reflex test, which `results` adds through `AddedTests` at the visit's own rate card (ADR-112); move an item's status; view a visit, or a site's visits of a day (ADR-142); correct its referring doctor with a reason, each correction kept in `referrer_correction` with who was named before (ADR-074); list the back-entered visits awaiting review, and mark one reviewed once, with a note (`orders.back-entry.review`; ADR-092); list the visits whose patient withdrew their consent to testing (`orders.visit.cancel-tests`; ADR-133); `Visits.idsOf`, the visits of a person's records, for the modules that check their own records after a merge
- **Metering.** It calls `UsageMeter` for each visit, which feeds the plan limits (plan §5.2).

### 22.12 `billing` (BILL)

**Purpose.** Bills of Supply, payments, dues and the day-end close.

- **Owns:**
  - `bill_series` (site, financial year, prefix, next value)
  - `bill` (number, visit, lines, packages, totals in paise, and a copy of the visit's rate card and reference; Issued → Cancelled, the cancellation being the issued refund that cancels it, ADR-055; a copy of what it says of the lab, ADR-135; and of the client its rate card names, ADR-153; and the card's ID, ADR-156). A package is one line at its price with its tests beneath (ADR-052). A bill copies its visit's approved discount and shows its subtotal, the discount and the total (ADR-053).
  - a visit's later bills, each marked supplementary: for tests added after it was billed, without a discount (ADR-112)
  - `discount` (a visit's discount, asked for before its bill as a percent or an amount with a reason: approved at once within the requester's limit, and otherwise waiting until someone else whose limit covers it approves or refuses it; a visit has at most one waiting or approved, and isn't billed while one waits, nor on one given before its tests changed; ADR-053, ADR-112)
  - `bill_wording` (the accounting code and closing words the lab admin gives a site's bills; ADR-135)
  - `payment` (cash, UPI through the gateway, UPI, card or bank transfer recorded by hand with its reference (ADR-120), part of one of the patient's advances, or a bill's share of a payer's receipt and the tax deducted from it; who received it)
  - `payer_receipt` and `payer_receipt_line` (a payer's transfer or cheque for one bill or many, with the tax deducted from each: a cheque waits until it clears or is returned, and its bills take nothing else meanwhile; ADR-136)
  - `upi_request` (a bill's UPI QR for the exact amount through the lab's gateway: waiting, then paid, cancelled or unmatched when its money could no longer be applied; at most one waiting per bill; ADR-062)
  - `unmatched_payment` (money the gateway took that its bill could no longer take, with its UTR and why, listed for whoever approves refunds until the gateway's refund reference is recorded; ADR-062)
  - `advance` (money a patient pays at a site before a bill, by cash, UPI, card or bank transfer, acknowledged with a receipt numbered per site and financial year from the site's bill prefix, such as `GGN1/2627/A00042`; spent on the patient's bills at any site, never beyond what is left; its cash counts toward the patient's cash of the day; ADR-054)
  - `bill_message` (each message that told a patient what their bill came to: its channel, when and by whom; ADR-159)
  - `bill_due` (what is left to pay on each bill, kept as it is paid, so dues are listed and totalled by site or patient without adding up every payment; ADR-054)
  - `refund` (money given back for a bill or an advance, by cash, UPI, card or bank transfer, with a reason: cancelling a bill and giving back all paid on it, part of a bill paid in full, or what is left of an advance; asked for by a biller and issued by someone who approves refunds, at once when they asked; numbered when issued; ADR-055). Its kind says what it does: `refund`, `cancellation` (the bill and its tests), `rebill` (the bill only, what was paid becoming an advance), `reversal` (one payment, as if never recorded) or `credit` (lowers what is due); ADR-139
  - `day_end_close` (for each staff member, site and day in IST, the site being the counter: the cash, UPI and card money expected from what they took and gave back, what they counted, the day's bills, discounts, dues and refunds, and the reason for any difference; once made, that day takes no more of their money at the site; ADR-056)
- **Must always hold:**
  - bill numbers are gapless per site and financial year, and at most 16 characters (§6.4)
  - an issued bill is never edited; changes are refunds of one of the five kinds, with reasons (ADR-139)
  - the payment form never fills in the amount (ADR-139)
  - cash of ₹2 lakh or more is blocked (§12.5)
  - a day-end close can't be finalised with an unexplained difference
  - exempt diagnostic services go on a Bill of Supply, and taxable lines go separately (plan §4.5)
- **Publishes:** `BillIssued`, `PaymentReceived`, `BillCancelled`, `BillCredited`, `RefundIssued`, `DayEndClosed`
- **Listens to:** `PaymentConfirmed`, from `integration`
- **API:** create a bill from a visit (idempotent); ask for, approve, refuse and withdraw a visit's discount; take a payment; take an advance (idempotent) and list a patient's; ask for a refund or a cancellation (idempotent), and approve, refuse or withdraw it; list the gateway payments to give back, and record the gateway's refund of one; dues, by site or patient; the visits with a test on no bill (ADR-139); close one's own day at a site (idempotent), with its float and what was banked or handed over, or another's with a reason (`billing.close.manage`, ADR-139), and a day's closes with who hasn't closed. Each payment has a printable receipt, without a number of its own (ADR-056). Record a payer's receipt (idempotent), clear or return its cheque, and record its tax certificate; what each payer owes (ADR-136); each client's account, and its statement of up to 31 days (ADR-156); a site's registers of bills, discounts, refunds, dues by age and money (ADR-137, ADR-139), saved in the browser as CSV or for Excel. Tell a patient by WhatsApp or SMS what their bill came to (idempotent; ADR-159). The Tally export comes in Phase 2.

### 22.13 `specimen` (SPEC)

**Purpose.** Tubes, from label to disposal.

- **Owns:** `sample_id_block` (site, range, and whether it is a normal or downtime block), `specimen` (sample ID, visit, tube type, the tests it carries, status and times, and its entry mode: `live`, or `back_entry` with when it was entered), `rejection` (coded reason and the recollection task), `storage_rack` (a site's rack, its size and temperature), `storage` (a sample's rack and position), `retention` (days kept, per tube type), `disposal` (when, by whom, and the waste category); an aliquot is a `specimen` that names the sample it was poured from
- **Status:** Labelled → Collected → In transit → Received → Accepted or Rejected → Stored → Disposed
- **Must always hold:**
  - a sample ID is unique within the tenant and never reused
  - each tube gets one label showing its tube type and at least two identifiers (plan §3.3), and when it is taken if its tests say
  - tests taken at different times never share a tube; one at any time shares the first timed tube of its type (ADR-130)
  - at receipt, the sample is checked against the stability limits of each of its tests, at the temperature it was sent at, and a breach raises a warning (plan §3.3, ADR-111)
  - every rejection has a coded reason and creates a recollection task, and rejections count as a quality indicator
  - an accepted sample is rejected only while each of its tests is still at the bench; in the same transaction its tests go back to Ordered and the modules that worked on it set that work aside, through `AcceptedSampleWork` (ADR-102). A disposed sample isn't rejected; a stored one is, and keeps its place (ADR-147). A sample isn't disposed of while one of those modules says it is still needed: a test unfinished, a critical alert open or a report unsigned
  - a sample accepted with remarks, such as haemolysed, carries them to its aliquots, its tests and the report, and they never change (ADR-145)
  - one collected that never came is rejected as lost or broken, without a receipt (ADR-145)
- **Publishes:** `SpecimenCollected`, `SpecimenSent`, `SpecimenReceived`, `SpecimenAccepted`, `SpecimenRejected`, `SpecimenAliquoted`, `SpecimenTestAdded` (ADR-112)
- **Downtime kit** (ADR-092): the lab admin reserves downtime blocks of 50 to 1,000 sample IDs for a site, cut from the lab's serials so they never collide, and never drawn by labelling, and prints their labels, or a run of them, with the word DOWNTIME and room for the patient's name. For a back-entered visit, staff enter each tube it needs with its pre-printed ID, from a downtime block of the visit's site and unused, its real times of collection and receipt, and who collected it, chosen from the staff who may; the samples are recorded as received, and the bench accepts them as any sample.
- **API:** print labels through `connect`; collect; send to the lab at a temperature (`specimen.sample.send`); receive one sample or a batch; accept or reject, a received sample or an accepted one (ADR-102); `AcceptedSampleWork`, which a module that tests samples implements to set its unfinished work aside when an accepted sample is rejected; `SampleTests`, which puts an added test on an accepted sample in its tube, taken when the test asks (ADR-130), within its fewest stability hours (ADR-112); the message asking a patient back for a new sample (ADR-087); the samples waiting at a site, by the step they wait for (ADR-142); store and retrieve; reserve, list and print downtime blocks (`specimen.downtime.manage`); back-enter a back-entered visit's samples (`specimen.sample.back-enter`); `Specimens.find`, a sample's site, visit, tests and steps, for the modules that test it

### 22.14 `instruments` (INST)

**Purpose.** Analyzers, their configuration, host query and result import.

- **Owns:** `analyzer` (site, make and model, dialect, network or serial connection settings, device), `test_mapping` (an analyzer's code to a parameter of a test), `accepted_sample` and `accepted_test` (the samples order caches and results are matched with), `instrument_message` (the raw frames, plus the host queries read from them), `instrument_result` (each result's exact text and outcome; the unmatched queue is those whose sample ID is unknown), `interface_validation` (the ISO 15189 evidence for each analyzer). ADR-043, ADR-124, ADR-125 and ADR-134 (HL7 analyzers that ask for their tests) have the design.
- **Must always hold:**
  - every imported value keeps its raw frame and the exact text received
  - a value maps to a test only through an approved mapping
  - a value sent without a unit is in the parameter's unit only when its approved mapping says so, and keeps that it was assumed (ADR-127)
  - a mapping may approve up to five spellings of the parameter's unit, which never convert a value (ADR-144)
  - one code may be mapped to several tests: the value goes to the one the tube was taken for, and to none on its own when it was taken for two (ADR-144)
  - results for unknown sample IDs wait in the unmatched queue and are never dropped
  - an analyzer's results reach patients only after its interface validation is approved (plan §4.3)
- **Publishes:** `InstrumentResultReceived`, `QcResultReceived`, `UnmatchedResultQueued`
- **Listens to:** `SpecimenAccepted` and `SpecimenTestAdded`, to push orders into the cache; `SpecimenRejected` and `OrderItemsCancelled`, to take them out (ADR-144)
- **API:** analyzer and mapping admin; the unmatched queue, each result assigned to its sample, which matches it again, or dismissed with a reason (ADR-044); interface validation; `Analyzers`, each analyzer's name and site and what it measures by its approved mappings, and `QcMeasurements`, the control values of a message, for `quality` (ADR-083, ADR-123); `InstrumentResults.find(ids)`, each result's exact text, for LIS verification (ADR-085)

### 22.15 `quality` (QUAL)

**Purpose in Phase 1.** Internal QC, the QC gate, the data behind NABL symbol control, LIS verification and the parallel-run comparison. The full quality system follows in Phase 2.

- **Owns:** `qc_material` (lot, level, expiry), `qc_target` (the lab's own mean and SD for each analyzer, test parameter and material, so lot and level), `qc_run` (a test's QC on an analyzer, and what the rules made of it), `qc_result` (each value, the target it was compared with and the rules it failed), `qc_rule_set` (the Westgard rules chosen for each test), `qc_violation` (with its corrective action and whether it changed the measurement, its resolution, the later run that passed and what the review of the results at risk found; ADR-083, ADR-126), `qc_control_id` (which material a sample ID is on an analyzer) and `qc_reading` (each control value an analyzer sent, and whether it was recorded, waits or was dismissed; ADR-123), `accreditation` (a site's NABL certificate number, dates, symbol and suspension) and `accreditation_scope` (the tests in its scope, with when each was added and removed; ADR-084), `lis_verification` (a run over a site and period, what it concluded and its review) and `lis_verification_value` (each value it compared: the analyzer's, the stored and the printed; ADR-085), `parallel_run` (a comparison of the old LIS's export with Lab OS's values at that moment, keyed by Lab OS's sample ID, with its counts) and `parallel_run_difference` (each difference it found, its kind and the two systems' text, never a sensitive test's values, and its explanation, given once; ADR-094)
- **Must always hold:**
  - a rejection-rule violation blocks validation of that test on that analyzer until someone resolves and documents it (plan §3.4)
  - a result needs a QC run that passed in the hours before it was measured; the lab chooses whether one without is let through, warned of or held (`qc_requirement`, ADR-145)
  - QC targets are the lab's own, with the lot recorded
  - the results measured since the last good run are listed for each violation, and one with validated results is resolved only with what their review found (ADR-126)
  - LIS verification covers at least 10 test types every six months, comparing the raw analyzer value with the stored and printed values (plan §3.7)
  - a parallel run ends with no unexplained difference in results, flags or report content (plan §9.4): every difference a comparison finds is explained, once (ADR-094)
- **Publishes:** `QcViolationRaised`, `QcViolationResolved`
- **Listens to:** `QcResultReceived`
- **API:** QC entry; the control IDs of each analyzer, and the values waiting to be recorded (ADR-123); a violation's corrective action, its results at risk and its resolution, which declare `MeasuredResults`, provided by `results` (ADR-126); Levey-Jennings data; `Quality.held(subjects)`, the tests on analyzers whose violations are open (ADR-083); `Accreditations`, what a site's report may claim on a day (ADR-084); the LIS verification report, which declares `VerifiableResults`, provided by `results`, and `PrintedValues`, provided by `reporting`, so neither is called by `quality` (ADR-085); the parallel-run comparison and its explanations, which declare `ComparableResults`, provided by `results` (ADR-094)

### 22.16 `results` (RSLT)

**Purpose.** Result values, calculations, rules, technical validation and critical values.

- **Owns:**
  - `test_result`: each test an accepted sample carries, at the version ordered, with the patient's sex and age at collection that chose its ranges, and its technical validation (ADR-044)
  - `result`: each parameter of a test result, and its current revision
  - `result_revision`: every value a result had, never changed: the value as received or entered and as reported, unit, flag and the range used with its critical limits (a value beyond one is flagged critical-low or critical-high, ADR-068; a value of an answer list is flagged abnormal or normal as its answer is marked, and an analyzer's value outside the list not-in-list, which blocks validation; ADR-067); the source, an analyzer's result or a technologist's entry; the reason it replaced the one before; and its kind, an entry, a rerun of the same sample (as is an analyzer's value that replaces one) or a dilution, which keeps the reading and its factor from 2 to 10,000 and reports the reading times the factor (ADR-069). The delta check made, when the parameter has a rule and the patient a last validated value of the test within its days: that value, its test result and when it was collected, the rule used, and whether it failed, which makes the test need review (ADR-070). A calculated value is worked out by its version's formula whenever a value it uses is recorded, from the source calculated, and keeps that formula; inputs that don't give a number record that it can't be calculated (ADR-071)
  - `test_result`'s status gains Cancelled, when its test is cancelled at the visit: it keeps its values, leaves the worklists and never changes again (ADR-100)
  - `test_result`'s status gains Sample rejected, when its sample is rejected after acceptance: it keeps its values and is never validated or reported, and the recollected sample gets a new test result, so an order item has one test result in use and any number set aside (ADR-102)
  - `test_reopening`: each time a validated test was reopened, before its report was signed (ADR-101) or for an amendment (ADR-073): why, who asked, when, and who had validated it; the test's screen shows the latest while it waits
  - `critical_alert`: one a test result's critical value opens, due within the lab's call time, and closed as called or replaced; overdue once past its time (ADR-068), when the escalation contact gets one SMS if the alert is still open (ADR-088)
  - a `critical_alert` with `corrects` asks for a call back (ADR-105): the alert it names closed with a call that reached someone, and the test's value was then replaced by one that isn't critical. It closes only with a call
  - `critical_call`: each call about an alert: whom, as what, the number, whether they were reached and their read-back; never changed
  - `critical_policy`: the lab's call time, 30 minutes unless the lab admin sets 5 to 240, and its optional escalation contact (ADR-088)
  - `reflex_order`: a test a validated value calls for by its version's rule: proposed, then approved or declined by a signatory, or withdrawn when its test is reopened or cancelled (ADR-112)
  - `history_import` and `migrated_result`: the lab's earlier results, imported from its old LIS as CSV by the lab admin, each a parameter's value as the old system gave it, with its source reference, its patient found by lab reference, and the import it came in; never changed, and never reported, signed or sent. Delta checks take a migrated value as the patient's last when it is the latest, and the report's earlier results show migrated ones beside Lab OS's (ADR-093)
  - `range_correction`: a signatory's decision, with a reason, to read chosen results again by a later version's ranges (ADR-145)
- **Must always hold:**
  - a test result keeps whether its visit is urgent, and the worklist lists urgent tests first
  - an analyzer's value keeps the result status it was sent with; one not final or a correction, and a parameter analyzers sent more than once, are validated on their own (REQ-RSLT-025)
  - a value behind a limit sign, such as `>500`, is flagged where every value the sign allows is beyond a limit of the range used, and is not numeric otherwise; a value of a patient no one range applies to is still compared with the tightest critical limits of the ranges that might, and is flagged critical beyond them (ADR-104)
  - a value of a patient whose birth date is approximate is read against a range only when every age they may be has the same limits, and against the strictest critical limits of them all (ADR-128)
  - an analyzer's value without a unit that no approved mapping gives one is compared with nothing and needs review (ADR-127)
  - a pregnant patient's value is read against the range for the trimester on the day of collection, where the parameter has ranges by trimester, and never against an ordinary one in its place (ADR-110)
  - when a visit's sex, birth date or pregnancy is corrected, a test not yet validated is read again at once, each value that reads differently as a new revision of the same value; a validated test is never changed, says so, and is read again when a person reopens it (ADR-103)
  - a parameter that can't be measured says why, from a list, and nothing is calculated from it; values that were another sample's are withdrawn with a reason and stay in the history (ADR-144)
  - no value is overwritten; each change is a new revision with a reason (plan §3.4)
  - a value beyond what is possible for its parameter is refused at entry; an analyzer's is kept, flagged and never validated (ADR-160)
  - a value typed for a parameter with a unit is a number, or one behind `<`, `>`, `<=` or `>=`; an analyzer's value is kept whatever it is (ADR-099)
  - calculations use versioned formulas, and record the version; one that uses age or sex is worked out again when the patient is corrected (ADR-149)
  - a critical value creates a call task at once, and escalates if the call isn't logged within the lab's time limit (plan §3.5): the alert opens in the transaction that records the value, and shows as overdue on the board past its time, when the lab's escalation contact, if it has one, gets one SMS, and the second contact one if that fails (ADR-068, ADR-088, ADR-146)
  - validation is blocked while the QC gate is closed
  - reflex tests run only within sample stability, with approval and billing (plan §3.4)
- **Publishes:** `ResultRecorded`, `ResultValidated`, `CriticalValueDetected`, `CriticalCallLogged`, `PatientResultsMoved` (ADR-141), `ResultRangesCorrected` (ADR-145)
- **Listens to:** `InstrumentResultReceived`, `SpecimenAccepted`, `SpecimenTestAdded` (ADR-112), `OrderItemsCancelled` (ADR-100)
- **API:** worklists; manual entry; reruns; validation, one result or a batch; `ResultReopening`, which reopens validated tests for `reporting`, with the reason the bench is shown (ADR-073, ADR-101); the critical-call log; the reflex tests waiting, and approving or declining one (`results.reflex-order.decide`, ADR-112); `TestResults.ofVisit`, a visit's test results with their reported values, for `reporting` (ADR-046); `quality`'s `VerifiableResults`, the test results LIS verification picks (ADR-085); importing the lab's earlier results and listing the imports (`results.history.import`, ADR-093); `TestResults.earlier`, a patient's earlier results of a test, Lab OS's and migrated ones, for the report (ADR-075, ADR-093)

### 22.17 `reporting` (REPT)

**Purpose.** Reports from draft to delivered: templates, the signatory engine, signing, versions, verification and delivery (§10).

- **Owns:**
  - `report`: one a visit, from its first validated test; only its site and progress (tests, validated, flagged), Draft or Ready and when it became ready. Its content is read afresh from the modules that own it until a version is signed (ADR-046)
  - `report`'s status gains Authorised, with when; an authorised report no longer follows its results (ADR-048)
  - `report`'s interim version, while a draft signed as an interim follows its results until its next version (ADR-076)
  - `report_version`: content hash; template ID, version and configuration hash; PDF location; SHA-256; status; signatory, certificate and signing time; retention date; the summary its verification page shows; amendment reason (from September); whether it is an interim, and whether it follows one (ADR-076)
  - `signing_certificate` (one in use per signatory, checked against the CCA's rules and their registered name), `sign_batch` and its items, which keep each PDF only until the batch completes or lapses (ADR-048)
  - a batch's helper, and its reason when declined or failed; each item's, and each version's, presence rule and evidence (ADR-049)
  - `delivery`: the version, channel, recipient and their relationship, language, hash of the link token, who sent it (none when automatic), status and times, failed checks and lock, the current opening's hash, and when it was first opened; `delivery_code`, each one-time code sent for a link; `delivery_settings`, whether reports go out on their own and how long links open (ADR-050)
  - `report_settings`: how the lab's reports print: how many of the patient's earlier results of each test a report shows, a cumulative report (ADR-075), the room its pre-printed letterhead takes (ADR-077), whether tests print by department (ADR-078), and the logo, typeface, sides and footer reports have (ADR-155)
  - `report`'s comment: what a signatory wrote on it for this patient, and when, which its next version prints (ADR-157)
  - `report_version_model`: the render model each version was signed from, so its copy for letterhead prints exactly what was signed (ADR-077)
  - `handover`: each person still to have a version, or to be told it was voided, why it hasn't gone, and how it was closed (ADR-142)
  - `outdated_version`: a signed version that no longer says what the lab's records say, why and since when, and a signatory's reason for keeping it as signed (ADR-103)
- **Version status:** Draft → Ready → Authorised (signed) → Released → Delivered. An amendment reopens the report as a draft or ready, and its next signing creates a new version and marks the old one Superseded (ADR-073). Voiding marks every version Voided (ADR-141). A draft with a validated test may be signed as an interim; it stays a draft until its next version, which supersedes the interim (ADR-076).
- **Must always hold:**
  - a report isn't signed while it carries a test validated against a sex or birth date since corrected (ADR-103), or a comment saved before one of its tests was validated (ADR-157); the report names each as a reason
  - only an eligible signatory signs: their qualification matches the department, their council registration is valid, the presence rule is met, and they use their own DSC or eSign (plan §4.3, plan §11). The signatory engine (ADR-047) checks the qualification, the registration and the report's completeness; the presence rule and the certificate are checked at signing
  - normal reports can be authorised in batches, but a report with flagged results needs individual review (plan §3.5); a value compared with no range, being not numeric or of a patient no range applies to, counts as flagged (ADR-104)
  - a report with tests outside a signatory's subjects is co-signed (ADR-106): the first signatory names up to two colleagues, each signs the departments within their own subjects on the one PDF, and the report is authorised by the last signature. A `co_signing` holds the PDF as signed so far and stands only while the report's row version is the one it names; its `co_signature` rows say who signs which departments and how each signed
  - the report queue lists urgent visits' reports first, says when more wait than it lists, and finds any report by its visit's number (REQ-REPT-031)
  - a signed PDF never changes; a correction is a new version with a reason, and everyone who received the earlier version is told (plan §3.5)
  - sensitive tests follow their release policy, with no automatic WhatsApp or SMS (plan §3.5, plan §4.4)
  - a report prints the NABL symbol and certificate number only when the site's accreditation is valid on the day and a test it did is in scope, and then marks every other test (ADR-084)
  - a report goes by WhatsApp or SMS only to a number on the patient's record, and only by a channel they agreed to, checked when it is sent (ADR-050)
  - before signing, a validated test goes back to the bench only with a reason, under the report's lock, and the report is counted again in the same transaction; with a signed version in force it goes back only by an amendment (ADR-101)
  - a report counts only the visit's tests still to be done: a cancelled test is neither waited for nor printed (ADR-100)
  - a report may be held for dues, but critical results never are (plan §3.5). The lab admin turns holding on with the delivery settings; a held report isn't sent on its own or by the desk, and goes out on its own once a payment clears the bill (ADR-072)
  - fetal sex never appears in any report, export or API (§10.2, plan §4.4)
- **Publishes:** `ReportAuthorised`, `ReportReleased`, `ReportDelivered`, `ReportAmended`, `DuesHoldEnded` (the lab stopped holding reports for dues, ADR-142)
- **Listens to:** `ResultValidated`, to assemble drafts; orders' `OrderItemsCancelled` and `OrderItemsAdded`, to count the report again without the cancelled tests (ADR-100) or with an added one (ADR-112); its own `ReportAuthorised`, to send the link on its own; `MessageSent` and `MessageFailed`, for each delivery's status (ADR-050); billing's `PaymentReceived`, `BillIssued`, `BillCredited` and its own `DuesHoldEnded`, to send a report held for dues once nothing holds it (ADR-072, ADR-142); consent's `ConsentGiven`, to send one that waited for a channel (ADR-142); connect's `PrintJobPrinted`, to mark a visit's tests Released once a print of its report comes out (ADR-098); orders' `VisitPatientCorrected`, identity's `PatientsMerged` and `PatientsUnmerged`, and its own `ReportAuthorised`, to list the signed reports left outdated (ADR-103, ADR-059)
- **API:** the report queue; preview, watermarked on every page and never stored (ADR-046); whether the signatory may sign, in the report's details, for holders of `reporting.report.authorise` (ADR-047); each signed version and its PDF; registering a signatory's certificate, and preparing and completing a sign batch, which the signing helper drives (ADR-048); authorising reports through the signatory's helper, and the batch's progress (ADR-049); reopening a signed report to amend it (ADR-073); the signed reports left outdated, and keeping one as signed (ADR-103); signing a draft as an interim (ADR-076); a visit's deliveries, sending a signed report's link, and the delivery settings (ADR-050); voiding a signed report and calling off an amendment (ADR-141); the reports to give, and recording that one was given or told (ADR-142); a marked copy of a version no longer in force (ADR-151); the report settings (ADR-075); a signed version's copy for letterhead (ADR-077); the verification page (ADR-048); the patient link page (ADR-050); `quality`'s `PrintedValues`, what each signed version printed, for LIS verification (ADR-085)

### 22.18 `analytics` (ANLY)

**Purpose in Phase 1.** Operational MIS and TAT boards (plan §5.3, ADR-086).

- **Owns:** nothing in Phase 1: it joins the modules' `rpt_*` views when asked. Projections built from events (`tat_sample`, `daily_counts`) and saved report definitions come when volume needs them
- **Must always hold:** it reads only `rpt_*` views and its own tables, writes nowhere else, and every figure can be traced back to its source rows; a visit whose every test was cancelled isn't counted (ADR-151)
- **Phase 1 views:** daily registrations, collections by payment mode, pending reports, TAT by test and priority, rejections, critical calls and QC violations; the TAT board of each site's tests not yet authorised, against the catalogue's targets (ADR-086)
- **Reads:** `orders.rpt_visit`, `catalog.rpt_test_version`, `results.rpt_test_result`, `results.rpt_critical_alert`, `specimen.rpt_rejection`, `reporting.rpt_report`, `reporting.rpt_report_version`, `reporting.rpt_delivery`, `billing.rpt_collection`, `quality.rpt_qc_violation`

### 22.19 `statutory` (STAT)

**Purpose.** The records the law has a lab keep and file. In Phase 1, the biomedical-waste register (ADR-109); the rest comes in Phase 2 (§21).

- **Owns:** `waste_bag` (bar code, category, weight, treatment at the site, who closed it when, its handover, and its strike-out with the reason), `waste_handover` (the facility, vehicle, who took the bags, the facility's receipt number, by whom and when)
- **Must always hold:**
  - a bar code names one bag that stands; an entry is never changed or deleted, only struck out with a reason, and only before the bag leaves
  - a bag leaves once, from the site it is at, and a handover is final
  - staff choose the category and the treatment; Lab OS never suggests either
  - no plan leaves the register out (plan §5.2)
- **Publishes** and **listens to:** nothing
- **API:** the bags waiting at a site; record a closed bag; strike one out (`statutory.waste.correct`); hand bags over (`statutory.waste.record`); a site's register over up to 31 days (`statutory.waste.view`)

---

# Part D: Working solo with AI coding tools

## 23. Working with AI coding tools

### 23.1 `CLAUDE.md`

Keep a short `CLAUDE.md` at the repository root. It is the first thing your coding assistant reads, so it holds the hard rules and points to everything else:

```markdown
# Lab OS

Multi-tenant SaaS LIS for Indian pathology labs.
Plan: docs/plan.md · How to build: docs/implementation-guide.md
Decisions: docs/adr/ · Module specs: docs/modules/
Requirements: docs/requirements/

## Hard rules
- No patient data in code, tests, fixtures, logs or prompts. Use libs/testkit.
- Every tenant table has tenant_id and a row-level security policy. Never bypass it.
- A module uses only its own schema; other modules only via their API or events.
- Use cases: permission check, audit event, idempotent creates, problem details.
- No AI/ML in the product. Automation is deterministic rules the lab configures.
- Clinical logic (formulas, ranges, rules) needs a source and pathologist approval.
- State rules live in rule-packs, never in code.

## Commands
./dev up · ./gradlew check · pnpm -r test · ./dev e2e

## Adding a feature
Copy the structure of "register a patient" in the identity module.
```

### 23.2 Task loop

1. Pick the requirement and read the module brief.
2. If anything changes, update the brief and the requirement registry first.
3. Write the tests first, tagged with requirement IDs.
4. Implement inside one module. Contract changes start in `contracts/`.
5. Run `./gradlew check` and the web tests locally.
6. Review the diff yourself against §23.3, then open the PR. CI must pass before you merge.

Keep each task small enough to review in one sitting: one requirement, or one screen.

### 23.3 Review checklist

- [ ] New tables have `tenant_id` and a row-level security policy, and no path crosses tenants
- [ ] A new secret column or table (a hash, key or token) is excluded from the module's tenant export part (ADR-091)
- [ ] A permission check (`@Requires` and `policy.require`) with the right purpose
- [ ] An audit event for every compliance-relevant action
- [ ] No patient data in logs, errors or fixtures
- [ ] Creates are idempotent, and updates use ETags
- [ ] The migration is backward-compatible (expand, then contract)
- [ ] Errors are problem details with stable codes, and UI strings are in the i18n files
- [ ] Clinical logic cites its source, and the pathologist's approval is recorded
- [ ] Tests carry requirement IDs, and high-risk paths are covered
- [ ] Any new dependency has an allowed licence (§8.7), no known vulnerabilities, and active maintenance
- [ ] The docs, the brief or an ADR are updated if behaviour or a decision changed

### 23.4 Guardrails

- **What never goes into an AI tool:** production data, lab documents with patient details, unscrubbed analyzer captures, secrets and credentials. Sending them would breach our processing agreements with labs (plan §4.2).
- **No weakened checks.** Don't let an assistant weaken a check to get a build passing. Turning off tests, row-level security, permission checks or lint rules needs your explicit decision, and an ADR if it is permanent.
- **Drafts, not answers.** Treat generated clinical, compliance and security code as a draft, and check it against its source.
- **One module per task.** Keep the assistant inside one module per task. Cross-module changes start with the contracts.
- **Nothing AI in the product.** The product itself contains no AI/ML (plan §12.2 rule 10).

---

# Part E: Checklists

## 24. Checklists

### 24.1 Weekly release

- [ ] CI is green on the release commit, and the validation report is built
- [ ] Changes that affect results or reports are behind flags, switched off, and listed in the release notes
- [ ] Migrations only expand, apart from removing columns that have been unused for a release
- [ ] The release notes and validation report are published in the ops console and the staff web
- [ ] The checks after deployment pass, and error rates and latency stay normal for 30 minutes

### 24.2 Onboarding a lab (technical)

- [ ] Contract and DPA signed; tenant created with its plan and sites, each site on its state's rule-pack
- [ ] Bill-series prefixes and sample-ID blocks allocated; downtime labels and paper forms printed
- [ ] Users and roles set up; signatories registered with their council registrations and DSC certificates
- [ ] Catalogue mapped to the base catalogue; prices and rate cards imported
- [ ] Report templates configured, and approved by the lab's pathologist
- [ ] Lab Connect installed and enrolled; analyzers configured, mapped and interface-validated
- [ ] The lab's WhatsApp account and DLT registration done, and its templates approved
- [ ] The payment gateway connected, or manual UPI only
- [ ] Two internet links in place (plan §3.9)
- [ ] The parallel run complete, and the validation pack signed (plan §5.5)

### 24.3 Pilot go-live

- [ ] The Phase 1 exit criteria are met and recorded (plan §9.4)
- [ ] A downtime kit at every counter, and staff trained to use it
- [ ] Runbooks written (§16.3), and the status page live
- [ ] Support hours and the WhatsApp support line announced
- [ ] You are at the lab for the first two weeks

### 24.4 Incident: the first hour

- [ ] Contain it (revoke keys, devices or sessions; block traffic) and preserve the evidence (logs, snapshots)
- [ ] Open the incident record, and start the timeline in the breach register
- [ ] Decide whether it must be reported to CERT-In, which has to happen within 6 hours (plan §4.2)
- [ ] Tell the affected labs at once with what is known, so each can tell the Board and its patients (plan §6.5)
- [ ] Post on the status page

---

## Glossary

Terms that aren't already in plan §16.

| Term | Meaning |
|---|---|
| Backend-for-frontend (BFF) | The server keeps the sign-in tokens, and the browser holds only a session cookie |
| Crypto-shredding | Making data unreadable for good by destroying the key that encrypts it |
| DLT | The registration platform for SMS senders under TRAI's rules |
| Golden file | An approved output that a test compares against |
| Host query | An analyzer asking the LIS which tests to run for a barcode |
| JCS | JSON Canonicalization Scheme (RFC 8785): one exact byte form for a JSON document, so it hashes the same everywhere |
| MLLP | Minimal Lower Layer Protocol, the framing for HL7 v2 messages over TCP |
| mTLS | Mutual TLS: both sides of a connection present certificates |
| PKCS#11 | The standard interface for cryptographic tokens, such as DSC USB tokens |
| Principal entity | Under DLT rules, the business that sends the messages: here, the lab |
| Row-level security (RLS) | PostgreSQL policies that decide which rows a database user can see or change |
| TSA | Time-stamping authority: a service that adds a trusted time to a signature (RFC 3161) |
| UUIDv7 | A time-ordered unique ID that any device can generate |
| Walking skeleton | The thinnest end-to-end version of the system, deployed and working |
| WABA | WhatsApp Business Account |

## Change log

| Version | Date | Change |
|---|---|---|
| 1.0 | 25 Oct 2026 | First version, from the implementation-planning discussion. Agreed defaults: one guide next to `plan_1.md`, full detail through Phase 1, and AWS Mumbai with Hyderabad for disaster recovery |
