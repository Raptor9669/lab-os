# Lab OS

A multi-tenant laboratory information system for Indian pathology labs, from single-room labs to
chains. One cloud service holds every lab's records; a small agent, Lab Connect, links each lab's
analyzers and printers to it.

| Read | For |
|---|---|
| [`docs/plan.md`](docs/plan.md) | What we build and why: scope, compliance, architecture |
| [`docs/implementation-guide.md`](docs/implementation-guide.md) | How we build it: conventions, build order, module briefs |
| [`docs/adr/`](docs/adr/) | Decisions, with their reasons |
| [`docs/requirements/`](docs/requirements/) | Requirements, each traced to the tests that verify it |
| [`docs/runbooks/`](docs/runbooks/) | Procedures: onboarding a lab, a breach, the restore and downtime drills |
| [`CLAUDE.md`](CLAUDE.md) | The hard rules, for people and coding assistants alike |

## Status

The core LIS of Phases 0 and 1 (plan §9.4) is written and tested, except for what waits for a
decision, a contract or a machine we don't have. It is not ready for a pilot:

- **Approvals.** 117 of the 138 decisions it rests on are still Proposed (see the
  [index](docs/adr/README.md)) and wait for the owner, a pathologist, a chartered accountant or counsel.
- **Outside services.** SMS, WhatsApp and the payment gateway are test doubles. Files, keys and the
  audit anchor are local folders, and there is no production infrastructure code or monitoring.
- **Analyzers.** ASTM and HL7 v2 work over the network and a serial port with synthetic analyzers. No
  real model has a driver yet.
- **Lab Connect on Windows.** It has no installer, service or automatic update, and nothing of it has
  been tested on Windows.
- **Not built.** Tax invoices for anything taxable, and running accounts for credit payers. Nothing is
  deleted at the end of its retention period until counsel confirms the periods.

The [release record](docs/validation/release.yaml) lists the open defects, with what staff do
meanwhile. Phase 2, the SaaS launch and the network (plan §9.5), comes after the pilot.

What a lab can do today:

- **Front desk:** registration, with the DPDP notice, consent and patients' rights; visits,
  referring doctors and prescriptions; ABHA numbers, for patients who give them; billing on Bills of
  Supply, with rate cards, packages, discounts with approval, advances, dues, refunds, UPI, card and
  bank transfer, the cash cap and the day's close; a payer's cheque or transfer for many bills, with
  the tax it deducted; the accountant's registers; a parent's or guardian's consent for a child;
  sample labels printed through Lab Connect.
- **Samples and results:** collection, samples in transit and stability limits, acceptance, rejection
  and recollection, aliquots, storage and send-outs; worklists; analyzer results over ASTM and HL7
  through Lab Connect, and manual entry; calculations, versioned reference ranges, by trimester too,
  delta checks, reflex tests a signatory approves, and critical values with the call log and
  escalation.
- **Reports:** two-level validation; the signatory engine; templates rendered with Chromium,
  letterhead mode, panels, display units, interim, cumulative and amended reports; PAdES signing on the signatory's DSC
  token, in batches; QR verification; holding for dues.
- **Delivery:** WhatsApp, SMS and email, the doctor's copy, printing through Lab Connect, the
  release policy for sensitive tests, and the patient report page behind a DOB or OTP check.
- **Quality:** internal QC, typed or read from analyzers, with Levey-Jennings charts and Westgard
  rules, the QC gate, NABL symbol control, the LIS verification report, turnaround boards and basic
  MIS.
- **Statutory and compliance:** the biomedical-waste register, with each bag and its handover to the
  treatment facility; legal holds and the count of records past their period; emergency access to
  restricted results, with its review; technologists' registrations and training; and the data for an
  evidence certificate of a signed report.
- **Lab Connect:** labels, reports, analyzers and signing on the lab's own PC, with an encrypted
  buffer while the internet is down and an email when the PC stays offline.
- **For our team:** the ops console, to set up labs, assign plans and see their devices and failed
  messages; support sessions the lab approves; the tenant export.
- **Going live:** the downtime kit and back-entry, migration of earlier results, the parallel-run
  comparison and the validation pack (see [Going live](#going-live)).

Going live at the pilot still needs what no code supplies: the parallel run, the drills, the
penetration test, the pathologist's approvals, the signed validation pack and the production
infrastructure (plan §9.4).

## Getting started

You need JDK 25 (Temurin), Docker, and Node 24 with pnpm 12 (`corepack enable`).

```sh
pnpm install
./dev up            # PostgreSQL, Keycloak and Mailpit, migrated, with the demo tenant loaded
pnpm build:web
./dev server        # http://localhost:8080
```

Sign in as `desk`, with the password `demo` and a one-time code: every sign-in needs a second
factor (implementation guide §8.1). `./dev otp` shows the current code, or add the key
`NRQWE33TFVSGK3LPFV2G65DQEE` to an authenticator app. Each code works once.

Every demo account has that password and that authenticator: `admin`, `desk`, `phlebotomist`,
`technologist`, `signatory`, `quality` and `accounts`, one per standard role. `newcomer` has no
authenticator yet, so signing in as them shows a first sign-in: set one up, then sign in again
with it. The demo lab, Demo Diagnostics, has two sites and 500 synthetic patients, and is on the
Lab plan. It has three tests of its own to order, result and report, `DEMO-CBC`, `DEMO-GLUF` and
`DEMO-CREA`, each with a walk-in price, and two referring doctors. Their ranges and critical limits
are placeholders that no pathologist has reviewed. The end-to-end tests add their own tests, rate
cards and doctors to the same lab, coded `E2E…`; `./dev reset` starts again from empty.

Plans are data, in `server/src/main/resources/saas/plans.yaml`: each version lists the features it
includes and the limits it sets (ADR-008). Code asks whether a lab's plan includes a feature,
never which plan it is on. A published version never changes; add a new version instead.

The test catalogue screen maps a lab's own tests onto the India base catalogue: `admin` imports a
CSV test list and proposes base tests, and `signatory`, the pathologist, approves or rejects each
mapping. Locally the base catalogue is `tools/dev/demo-base-catalogue.csv`, a few tests that no
pathologist has reviewed; the product ships the reviewed `catalog/base/tests.csv`.

The privacy notice screen shows the lab's DPDP notice for patients in each of its languages, and
every earlier version exactly as patients were shown it. `admin` publishes the next version from
the notice text counsel approved, with the lab's own details. Locally the notice text is
`tools/dev/demo-notices/`, which counsel has not approved; the product ships the approved texts
from `server/src/main/resources/consent/notices/`.

A patient's record shows what they agreed to and declined under the notice, purpose by purpose.
`desk` takes their consent on the desk tablet: the patient reads the notice in their language,
ticks the purposes they agree to, and confirms with a code sent by SMS or WhatsApp to a number on
their record; they are then sent a receipt. Locally no message leaves the machine: the fake sender
delivers each one to Mailpit, addressed to `<mobile>@sms.labos.invalid` or
`<mobile>@whatsapp.labos.invalid`, where the code can be read.

The desk can instead invite the patient to choose on their own phone, from the record's "On the
patient's phone": by a QR code on the desk's screen, or a link sent by SMS or WhatsApp, which
Mailpit catches too. The link opens a page the server renders, at http://localhost:8080/c/…, that
needs no sign-in. To open it from a phone on the same network, start the server with
`LABOS_PATIENT_PAGES_URL` set to this machine's address, such as `http://192.168.1.20:8080`.

Withdrawing takes fewer steps than consenting. At the patient's request, `desk` withdraws any
purpose from the record's "Withdraw consent", with no code. Every receipt also carries a link to
the patient's privacy page, at http://localhost:8080/p/…, where they withdraw what they tick.

Patients ask the lab to act on their rights: access, correction, erasure, naming a nominee, or a
grievance. `desk` records a request from the record's "Rights requests", checking the patient's
identity by a document or a code; the patient can also make one on their privacy page, confirmed
by a code. `admin` works them from "Rights requests" in the navigation, soonest due first, and
closes each with an answer the patient reads on their privacy page. Each type's period to answer
is `labos.consent.rights-requests` in application.yaml.

Anyone on staff reports a suspected breach from "Report a breach". `admin` works it from
"Breaches": assesses it, records CERT-In and the Board told on their own forms, outside Lab OS,
and chooses the patients affected, who are each sent a message linking to the notice on their
privacy page. The Board's notices and the patients' are made from the assessment; locally their
text is `tools/dev/demo-breach-notices/`, which counsel has not approved. A drill runs the same
procedure and tells no patient: `docs/runbooks/breach.md` is the procedure and the drill's script.
`admin` also keeps the lab's records of processing, opened from the privacy notice screen and
generated from the notice, the retention schedule and `consent/processing.yaml`.

Signed reports, and the audit anchors, are written to `tools/dev/.state/`, never overwritten. The
server signs with a local PKI it makes there on first start: a root and a time-stamping authority
trusted nowhere else. A signed report's QR code leads to http://localhost:8080/r/…, the public page
anyone holding the report verifies it on; set `LABOS_VERIFICATION_URL` to open it from a phone.

For hot reload of the staff web, run `./dev web` alongside `./dev server` and open
http://localhost:5173.

Our own team's ops console is on another site, http://127.0.0.1:8080, so it never shares the staff
web's cookies (ADR-035). Sign in as `operator`, with the same password and authenticator; `./dev
ops` serves it with hot reload on http://127.0.0.1:5174.

## Commands

| Command | Does |
|---|---|
| `./gradlew check` | Builds the server and Lab Connect, lints them, runs their tests and writes the traceability matrix |
| `pnpm check:web` | Lints, typechecks, tests and builds the web workspace |
| `pnpm lint:contracts` | Lints the API contracts |
| `./dev e2e` | Runs the end-to-end journeys in a browser, against the server and Keycloak |
| `./dev reset` | Deletes the local data and starts again from empty |
| `./dev otp` | Shows the demo authenticator's current one-time code |
| `./gradlew :tools:validation-report:validationPack` | Builds the release's validation pack from the test and journey results (ADR-095) |
| `./gradlew :tools:performance:gatlingRun` | Runs the load tests against a running server (ADR-096) |
| `./gradlew :server:checkLocalRestore` | Runs the restore check against the local database (ADR-097) |
| `./dev help` | Lists every `./dev` command |

The `Check` workflow in `.github/workflows/` runs all of these on every pull request, with the
dependency, secret, code and image scans (implementation guide §14.1).

## Local services

| Service | Address | Notes |
|---|---|---|
| Server and staff web | http://localhost:8080 | `./dev server`, with the `dev` profile |
| Lab Connect channel | wss://localhost:8443/connect/v1/channel | The server's port for Lab Connect PCs, with mutual TLS |
| Staff web, hot reload | http://localhost:5173 | `./dev web`; calls go through to the server |
| Ops console | http://127.0.0.1:8080 | Served by the server; `./dev ops` for hot reload on http://127.0.0.1:5174 |
| Keycloak | http://localhost:8081 | Admin console: `admin` / `admin` |
| Gotenberg | http://localhost:3000 | Renders report PDFs from `infra/gotenberg`; set `LABOS_RENDERER_PORT` to move it, and `LABOS_RENDERER_URL` for the server |
| Mailpit | http://localhost:8025 | Catches all email, and every SMS and WhatsApp message |
| PostgreSQL | `localhost:15432`, database `labos` | Set `LABOS_DB_PORT` to move it; `./dev psql` opens a shell |

Every credential above works only against these local containers.

## Lab Connect in development

Lab Connect is the agent on a lab's PC that prints its labels (ADR-042) and talks to its analyzers
(ADR-043). To run one against the
local server, build it, then make a code under **Lab Connect** in the staff web, signed in as the
lab admin, and enrol with the command the screen shows:

```sh
./gradlew :lab-connect:agent:installDist
lab-connect/agent/build/install/lab-connect/bin/lab-connect enrol --server http://localhost:8080 --lab demo-diagnostics --code <code>
lab-connect/agent/build/install/lab-connect/bin/lab-connect run
```

It keeps its key and certificate in `~/.lab-connect`, or in the folder `LAB_CONNECT_HOME` or
`--home` names. The local device CA lives in `tools/dev/.state/device-ca`. A printer added to the
PC is reached at its address on the lab's network, usually on port 9100. An analyzer added to it
is reached over TCP, at its address or on a port the agent listens on; with no analyzer at hand,
`./gradlew :lab-connect:agent:test` replays the recordings in `tools/replay/corpus/` through a
real link, and the results journey in `web/e2e/tests/results.spec.ts` sends a synthetic
analyzer's results to the agent on the loopback. Add analyzers under **Analyzers** in the staff
web; their values reach the bench under **Results** once a signatory approves the interface
validation.

A visit's report appears under **Reports** once its first test is validated, and a preview of its
PDF, watermarked on every page, comes from the local Gotenberg (ADR-046). The lab admin gives each
site the address and registration number its reports print under **Sites**; whether a site needs a
registration number comes from its state's rule-pack in `rulepacks/` (ADR-045). On a signatory's
page under **Staff**, the lab admin records their registered name, qualifications and council
registration; the report then tells the signatory whether they may sign it, by the subjects their
qualifications cover and each test's department (ADR-047).

A signatory authorises reports through the signing helper, on the PC their DSC token is plugged
into (ADR-049). Build it, choose the token's PKCS #11 library, and pair it with the code it prints,
entered under **Signing helper** in the staff web, where the lab ID is shown too:

```sh
./gradlew :lab-connect:signer:installDist
lab-connect/signer/build/install/lab-connect-signer/bin/lab-connect-signer token --library <path to the token's PKCS #11 library>
lab-connect/signer/build/install/lab-connect-signer/bin/lab-connect-signer pair --server http://localhost:8080 --lab demo-diagnostics
lab-connect/signer/build/install/lab-connect-signer/bin/lab-connect-signer run
```

It keeps its key and certificate in `~/.lab-connect-signer`, or in the folder
`LAB_CONNECT_SIGNER_HOME` or `--home` names, and asks for the token's PIN in a window for each
batch. With no token at hand, SoftHSM2 stands in for one; the reports journey in
`web/e2e/tests/reports.spec.ts` runs a test helper whose token is a file, with a certificate from
the local signing PKI in `tools/dev/.state/signing-pki`. Where a site's rule-pack has reports
signed on site, a Lab Connect agent of that site must be running on the same network.

## Going live

What a lab needs to move to Lab OS from its old system (plan §9.4), each under its own screen in
the staff web:

- **Downtime kit** (ADR-092): blocks of pre-printed downtime labels and the paper registration form,
  for when the internet is down; afterwards the desk back-enters each visit, analyzer results kept
  by Lab Connect attach by themselves, and the lab admin reviews each one under **Back-entry
  review**.
- **Earlier results** (ADR-093): the lab's history from its old LIS, imported from a CSV mapped to
  Lab OS codes and units, so cumulative reports and delta checks reach back before go-live.
- **Parallel run** (ADR-094): the old system's results for the same samples, compared value by
  value, flag by flag, with every difference listed until someone explains it.

For each release, `./gradlew :tools:validation-report:validationPack` builds the validation pack
the lab's quality manager signs (ADR-095): release notes, the requirements verified by tests and
journeys, the changes since the last release, and, for a go-live, the lab's own checklist and the
pathologist's sign-off. `docs/validation/release.yaml` records the release's known defects and the
changes it ships switched off.

The load tests in `tools/performance` (ADR-096) run the morning peak at the desk and scan to
screen against a running server, and fail when a target is missed; real numbers come from staging.
The restore check, `com.labos.RestoreCheck` (ADR-097), verifies a restored database before it
serves anyone: every lab's audit chain against its anchors, the tables' isolation, and the data
lost since the failure. The drills that use them are in `docs/runbooks/`.

## Container image

One image runs the server with the staff web it serves, and also applies the migrations. It
packages what the build has already tested:

```sh
./gradlew :server:bootJar && pnpm build:web
docker build --tag labos-server .
```

The [`Dockerfile`](Dockerfile) explains how to configure it, how to run the migrations, and how to run the restore check.

## Repository

| Folder | Holds |
|---|---|
| `server/` | The modular monolith: one Gradle project, one package per module |
| `contracts/` | The staff API, one OpenAPI document per module, and the server interfaces generated from it |
| `catalog/` | Reviewed reference data the server ships with: the India base catalogue |
| `web/` | The pnpm workspace: the staff web, the ops console, their packages and the end-to-end tests |
| `libs/testkit/` | Synthetic Indian test data. Real patient data never leaves production |
| `libs/astm/` | ASTM for analyzers: LIS01-A2 framing, LIS02-A2 records, and each model's dialect as data |
| `libs/hl7/` | HL7 v2 for analyzers: MLLP framing, result messages, acknowledgements, and each dialect as data |
| `libs/connect-protocol/` | The messages the server and Lab Connect exchange, and how they are encoded |
| `lab-connect/agent/` | Lab Connect, the agent on a lab's PC that prints labels and talks to analyzers |
| `lab-connect/signer/` | The signing helper, which signs reports on a signatory's DSC token |
| `lab-connect/common/` | What the agent and the signing helper share: the channel, credentials and certificate renewal |
| `infra/` | Keycloak realms and the report renderer's image; later, the OpenTofu infrastructure |
| `tools/` | The local environment, CI scripts, the validation report and pack, the load tests, and the analyzer replay corpus |
| `docs/` | The plan, the guide, the decisions, the requirements, the runbooks and the release's validation record |
| `build-logic/` | Gradle conventions shared by every project |
