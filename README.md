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
| [`CLAUDE.md`](CLAUDE.md) | The hard rules, for people and coding assistants alike |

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
Lab plan.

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

## Commands

| Command | Does |
|---|---|
| `./gradlew check` | Builds the server and Lab Connect, lints them, runs their tests and writes the traceability matrix |
| `pnpm check:web` | Lints, typechecks, tests and builds the web workspace |
| `pnpm lint:contracts` | Lints the API contracts |
| `./dev e2e` | Runs the end-to-end journeys in a browser, against the server and Keycloak |
| `./dev reset` | Deletes the local data and starts again from empty |
| `./dev otp` | Shows the demo authenticator's current one-time code |
| `./dev help` | Lists every `./dev` command |

The `Check` workflow in `.github/workflows/` runs all of these on every pull request, with the
dependency, secret, code and image scans (implementation guide §14.1).

## Local services

| Service | Address | Notes |
|---|---|---|
| Server and staff web | http://localhost:8080 | `./dev server`, with the `dev` profile |
| Lab Connect channel | wss://localhost:8443/connect/v1/channel | The server's port for Lab Connect PCs, with mutual TLS |
| Staff web, hot reload | http://localhost:5173 | `./dev web`; calls go through to the server |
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

## Container image

One image runs the server with the staff web it serves, and also applies the migrations. It
packages what the build has already tested:

```sh
./gradlew :server:bootJar && pnpm build:web
docker build --tag labos-server .
```

The [`Dockerfile`](Dockerfile) explains how to configure it and how to run the migrations.

## Repository

| Folder | Holds |
|---|---|
| `server/` | The modular monolith: one Gradle project, one package per module |
| `contracts/` | The staff API, one OpenAPI document per module, and the server interfaces generated from it |
| `catalog/` | Reviewed reference data the server ships with: the India base catalogue |
| `web/` | The pnpm workspace: the staff web, its packages and the end-to-end tests |
| `libs/testkit/` | Synthetic Indian test data. Real patient data never leaves production |
| `libs/astm/` | ASTM for analyzers: LIS01-A2 framing, LIS02-A2 records, and each model's dialect as data |
| `libs/connect-protocol/` | The messages the server and Lab Connect exchange, and how they are encoded |
| `lab-connect/agent/` | Lab Connect, the agent on a lab's PC that prints labels and talks to analyzers |
| `lab-connect/signer/` | The signing helper, which signs reports on a signatory's DSC token |
| `lab-connect/common/` | What the agent and the signing helper share: the channel, credentials and certificate renewal |
| `infra/` | Keycloak realms and the report renderer's image; later, the OpenTofu infrastructure |
| `tools/` | The local environment, CI scripts, the validation report, and the analyzer replay corpus |
| `build-logic/` | Gradle conventions shared by every project |
