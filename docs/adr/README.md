# Architecture decision records

Each record is a short note of one decision: its context, the decision and its consequences
(implementation guide §2). The plan wins over the records, and the records over the guide
(guide §1).

- **Accepted** records write down decisions already made in `docs/plan.md` (ADR-001 to 008 and
  016 to 021, plan §15) and `docs/implementation-guide.md` (ADR-009 to 015, guide §2).
- **Proposed** records come from building Phase 0. They describe what the code does now, and where
  it differs from the plan or the guide. Each says what changes if it is accepted.

A decision is never edited once accepted: a new record supersedes it, and the old one says so.
Number new records from the next free number.

| Record | Decision | Status |
|---|---|---|
| [ADR-001](ADR-001-language-and-framework.md) | Language and framework | Accepted |
| [ADR-002](ADR-002-modular-monolith.md) | Modular monolith | Accepted |
| [ADR-003](ADR-003-cloud-system-of-record-lab-connect-at-the-edge.md) | The cloud as system of record, with Lab Connect at the edge | Accepted |
| [ADR-004](ADR-004-fhir-at-the-boundary.md) | FHIR at the boundary | Accepted |
| [ADR-005](ADR-005-tenancy-and-per-tenant-keys.md) | Tenancy and per-tenant keys | Accepted |
| [ADR-006](ADR-006-data-roles-dpa-and-support-access.md) | Data roles, the DPA and support access | Accepted |
| [ADR-007](ADR-007-report-signing-dsc-helper-and-esign.md) | Report signing with the DSC helper and eSign | Accepted |
| [ADR-008](ADR-008-plans-and-entitlements.md) | Plans and entitlements | Accepted |
| [ADR-009](ADR-009-hosting-on-aws-in-india.md) | Hosting on AWS in India, with the web apps served by the server | Accepted |
| [ADR-010](ADR-010-uuidv7-ids-and-readable-numbers.md) | UUIDv7 IDs from the application, and readable numbers for people | Accepted |
| [ADR-011](ADR-011-per-tenant-audit-hash-chain.md) | Audit events sealed into a hash chain per tenant | Accepted |
| [ADR-012](ADR-012-contract-first-openapi.md) | Contract-first OpenAPI, with idempotency keys and problem details | Accepted |
| [ADR-013](ADR-013-configured-report-templates-and-server-rendered-patient-pages.md) | Configured report templates and server-rendered patient pages | Accepted |
| [ADR-014](ADR-014-lab-is-merchant-and-message-sender.md) | Each lab is the merchant for its payments and the sender of its messages | Accepted |
| [ADR-015](ADR-015-staff-identity-policy-and-server-side-sessions.md) | Keycloak organisations, a policy layer and server-side sessions | Accepted |
| [ADR-016](ADR-016-data-walls-between-our-products.md) | Data walls between our products | Accepted |
| [ADR-017](ADR-017-products-integrate-as-peers.md) | Products integrate as peers | Accepted |
| [ADR-018](ADR-018-practitioner-identity-hpr-and-council-registration.md) | Practitioner identity anchored on HPR ID and council registration | Accepted |
| [ADR-019](ADR-019-consent-artefacts-modelled-on-abdm.md) | Consent artefacts modelled on ABDM's, with purposes for doctors and the super app | Accepted |
| [ADR-020](ADR-020-cell-ready-architecture.md) | Cell-ready architecture | Accepted |
| [ADR-021](ADR-021-one-patient-app-codebase.md) | One patient app codebase for the lab-branded app and the super app | Accepted |
| [ADR-022](ADR-022-one-api-contract-per-module.md) | One API contract document per module | Proposed |
| [ADR-023](ADR-023-patient-candidates-through-b-tree-indexes.md) | Patient candidates come through B-tree indexes; pg_trgm only scores | Proposed |
| [ADR-024](ADR-024-enum-values-in-snake-case.md) | API enum values are lower-case snake_case | Proposed |
| [ADR-025](ADR-025-web-lint-and-type-tooling.md) | TypeScript 6.0 and the jsx-a11y-x plugin for ESLint 10 | Proposed |
| [ADR-026](ADR-026-detekt-2-alpha.md) | detekt 2.0 alpha, without type resolution in the check | Proposed |
| [ADR-027](ADR-027-supply-chain-policy.md) | Dependencies are a week old, from the registry, and scanned as shipped | Proposed |
| [ADR-028](ADR-028-journeys-in-the-check-pipeline.md) | End-to-end journeys run in the check pipeline, against the local stack | Proposed |
| [ADR-029](ADR-029-report-renderer-image-and-golden-tests.md) | The report renderer's image, and how golden tests compare reports | Proposed |
| [ADR-030](ADR-030-consent-ledger-captures-and-one-time-codes.md) | The consent ledger: captures, records by purpose, and one-time codes as evidence | Proposed |
| [ADR-031](ADR-031-consent-on-the-patients-own-phone.md) | Consent on the patient's own phone: invitations, patient links and the patient actor | Proposed |
| [ADR-032](ADR-032-withdrawal-and-the-privacy-page.md) | Withdrawing consent at the desk or from a link in every message | Proposed |
| [ADR-033](ADR-033-rights-requests.md) | Rights requests: identity checks, deadlines and outcomes | Proposed |
| [ADR-034](ADR-034-breach-register-and-records-of-processing.md) | The breach register, breach notices and records of processing | Proposed |
| [ADR-035](ADR-035-ops-console.md) | The ops console: its own host and realm, operators, and setting up a lab | Proposed |
| [ADR-036](ADR-036-patients-in-comply-mode.md) | Patients in Comply mode: the lab's own patient IDs, and importing patients | Proposed |
| [ADR-037](ADR-037-the-labs-tests-versions-and-reference-ranges.md) | The lab's tests: versions, parameters and reference ranges | Proposed |
| [ADR-038](ADR-038-the-walk-in-rate-card.md) | The walk-in rate card, quotes and the printed rate list | Proposed |
| [ADR-039](ADR-039-visits.md) | Visits: the site, the visit number, the copy of the patient, and metering | Proposed |
| [ADR-040](ADR-040-bills-of-supply-and-payments.md) | Bills of Supply from visits, bill numbers, and cash and manual UPI payments | Proposed |
| [ADR-041](ADR-041-samples-ids-tubes-and-their-steps.md) | Samples: sample IDs from site blocks, a visit's tubes, and collection to acceptance | Proposed |
| [ADR-042](ADR-042-lab-connect-devices-channel-and-label-printing.md) | Lab Connect: devices, the channel, and printing a visit's labels | Proposed |
| [ADR-043](ADR-043-analyzer-interfacing.md) | Analyzer interfacing: ASTM, the order cache, results kept until acknowledged, and approved mappings | Proposed |
| [ADR-044](ADR-044-results-ranges-flags-and-technical-validation.md) | Results: values as revisions, the range used, flags, and technical validation | Proposed |
| [ADR-045](ADR-045-rule-packs-and-site-details.md) | Rule-packs, and the details a site's documents print | Proposed |
| [ADR-046](ADR-046-reports-drafts-the-render-model-and-previews.md) | Reports: drafts from validated results, the render model, and previews | Proposed |
| [ADR-047](ADR-047-signatory-registry-departments-and-the-signatory-engine.md) | The signatory registry, departments and the signatory engine | Proposed |
| [ADR-048](ADR-048-signed-report-versions-certificates-files-and-verification.md) | Signed report versions, signatories' certificates, write-once files and verification | Proposed |
| [ADR-049](ADR-049-signing-helper-pairing-sign-requests-and-presence.md) | The signing helper, pairing, sign requests over the channel, and the presence rule | Proposed |
| [ADR-050](ADR-050-report-delivery-and-the-patient-report-page.md) | Report delivery by WhatsApp and SMS, and the patient report page | Proposed |
| [ADR-051](ADR-051-rate-cards-for-schemes-companies-b2b-clients-and-camps.md) | Rate cards for schemes, companies, B2B clients and camps | Proposed |
| [ADR-052](ADR-052-packages.md) | Packages | Proposed |
| [ADR-053](ADR-053-discounts-with-approval.md) | Discounts with approval | Proposed |
| [ADR-054](ADR-054-advances-and-dues.md) | Advances and dues | Proposed |
| [ADR-055](ADR-055-refunds-and-cancellations.md) | Refunds and cancellations | Proposed |
| [ADR-056](ADR-056-day-end-close-and-payment-receipts.md) | Day-end close and payment receipts | Proposed |
| [ADR-057](ADR-057-referring-doctors.md) | Referring doctors | Proposed |
| [ADR-058](ADR-058-prescription-capture.md) | Prescription capture | Proposed |
| [ADR-059](ADR-059-patient-merges.md) | Patient merges | Proposed |
| [ADR-060](ADR-060-fast-user-switching.md) | Fast user switching on shared PCs | Proposed |
| [ADR-061](ADR-061-tenant-secrets.md) | Tenant secrets, sealed with each lab's own keyset | Proposed |
| [ADR-062](ADR-062-upi-qr-through-the-lab-gateway.md) | A UPI QR for the exact amount, through the lab's own payment gateway | Proposed |
| [ADR-063](ADR-063-rejection-and-recollection.md) | Rejection and recollection | Proposed |
| [ADR-064](ADR-064-sample-storage-and-disposal.md) | Sample storage and disposal | Proposed |
| [ADR-065](ADR-065-aliquots.md) | Aliquots | Proposed |
| [ADR-066](ADR-066-send-outs.md) | Send-outs to reference labs | Proposed |
| [ADR-067](ADR-067-answer-lists-and-narrative-results.md) | Answer lists and narrative results, for manual tests | Proposed |
| [ADR-068](ADR-068-critical-values-and-the-call-log.md) | Critical values and the call log | Proposed |
| [ADR-069](ADR-069-reruns-and-dilutions.md) | Reruns and dilutions | Proposed |
| [ADR-070](ADR-070-delta-checks.md) | Delta checks | Proposed |
| [ADR-071](ADR-071-calculated-parameters.md) | Calculated parameters | Proposed |
| [ADR-072](ADR-072-holding-reports-for-dues.md) | Holding reports for dues | Proposed |
| [ADR-073](ADR-073-report-amendments.md) | Report amendments | Proposed |
| [ADR-074](ADR-074-correcting-a-visits-referring-doctor.md) | Correcting a visit's referring doctor | Proposed |
| [ADR-075](ADR-075-cumulative-reports.md) | Cumulative reports | Proposed |
| [ADR-076](ADR-076-interim-reports.md) | Interim reports | Proposed |
| [ADR-077](ADR-077-printing-on-pre-printed-letterhead.md) | Printing on pre-printed letterhead | Proposed |
| [ADR-078](ADR-078-department-layout-on-the-general-template.md) | Phase 1's departments on the general template, laid out by department | Proposed |
| [ADR-079](ADR-079-restricted-viewing-of-sensitive-results.md) | Restricted viewing of sensitive results | Proposed |
| [ADR-080](ADR-080-the-doctors-copy.md) | The doctor's copy | Proposed |
| [ADR-081](ADR-081-reports-by-email.md) | Reports by email | Proposed |
| [ADR-082](ADR-082-printing-reports-through-lab-connect.md) | Printing reports through Lab Connect | Proposed |
| [ADR-083](ADR-083-internal-quality-control-and-the-qc-gate.md) | Internal quality control and the QC gate | Proposed |
| [ADR-084](ADR-084-nabl-symbol-control.md) | NABL symbol control | Proposed |
| [ADR-085](ADR-085-lis-verification.md) | LIS verification | Proposed |
| [ADR-086](ADR-086-tat-boards-and-basic-mis.md) | TAT targets, the TAT board and basic MIS | Proposed |
| [ADR-087](ADR-087-the-recollection-message.md) | The message that asks a patient back for a new sample | Proposed |
| [ADR-088](ADR-088-escalating-overdue-critical-alerts.md) | Escalating an overdue critical alert by text message | Proposed |
| [ADR-089](ADR-089-support-sessions.md) | Support sessions | Proposed |
| [ADR-090](ADR-090-the-dead-letter-list-is-the-failed-messages.md) | The dead-letter list is the messages that failed for good | Proposed |
| [ADR-091](ADR-091-the-tenant-export.md) | The tenant export | Proposed |
| [ADR-092](ADR-092-the-downtime-kit-and-back-entry.md) | The downtime kit and back-entry | Proposed |
| [ADR-093](ADR-093-migrating-a-labs-earlier-results.md) | Migrating a lab's earlier results | Proposed |
| [ADR-094](ADR-094-the-parallel-run-comparison.md) | The parallel-run comparison | Proposed |
| [ADR-095](ADR-095-the-validation-pack.md) | The validation pack | Proposed |
| [ADR-096](ADR-096-performance-tests.md) | Performance tests | Proposed |
| [ADR-097](ADR-097-the-restore-check-and-the-drills.md) | The restore check and the drills | Proposed |
| [ADR-098](ADR-098-order-item-status-moves.md) | Order item status moves | Proposed |
| [ADR-099](ADR-099-hand-typed-measurements.md) | What staff may type for a measurement | Proposed |
| [ADR-100](ADR-100-cancelling-a-visits-tests.md) | Cancelling a visit's tests | Proposed |
| [ADR-101](ADR-101-sending-a-validated-test-back-before-signing.md) | Sending a validated test back to the bench before its report is signed | Proposed |
| [ADR-102](ADR-102-rejecting-a-sample-after-acceptance.md) | Rejecting a sample after it was accepted | Proposed |
| [ADR-103](ADR-103-correcting-a-patients-details.md) | Correcting a patient's name, sex or birth date | Proposed |
| [ADR-104](ADR-104-values-no-one-range-settles.md) | Values that no one range settles | Proposed |
| [ADR-105](ADR-105-calling-back-when-a-called-critical-value-is-corrected.md) | Calling back when a called critical value is corrected | Proposed |
| [ADR-106](ADR-106-co-signing-a-report-across-subjects.md) | Co-signing a report across signatories' subjects | Proposed |
| [ADR-107](ADR-107-which-forwarded-headers-the-server-believes.md) | Which forwarded headers the server believes | Proposed |
| [ADR-108](ADR-108-what-the-signing-helper-lets-its-token-sign.md) | What the signing helper lets its token sign | Proposed |
| [ADR-109](ADR-109-the-biomedical-waste-register.md) | The biomedical-waste register | Proposed |
| [ADR-110](ADR-110-reference-ranges-by-trimester.md) | Reference ranges by trimester | Proposed |
| [ADR-111](ADR-111-samples-in-transit-and-stability-limits.md) | Samples in transit, and stability limits | Proposed |
| [ADR-112](ADR-112-reflex-tests.md) | Reflex tests | Proposed |
| [ADR-113](ADR-113-panels.md) | Panels | Proposed |
| [ADR-114](ADR-114-display-units.md) | Display units | Proposed |
| [ADR-115](ADR-115-retention-engine-and-legal-holds.md) | The retention engine and legal holds | Proposed |
| [ADR-116](ADR-116-emergency-access.md) | Emergency access to restricted results | Proposed |
| [ADR-117](ADR-117-technologist-registration-and-training.md) | Technologist registration and training hours | Proposed |
| [ADR-118](ADR-118-data-for-an-evidence-certificate.md) | The data for an evidence certificate | Proposed |
| [ADR-119](ADR-119-abha-on-the-patients-record.md) | An optional ABHA number and address on the patient's record | Proposed |
| [ADR-120](ADR-120-card-and-bank-transfer-payments.md) | Card and bank transfer payments, recorded by hand | Proposed |
| [ADR-121](ADR-121-offline-alerts.md) | Offline alerts for a site's Lab Connect PC | Proposed |
| [ADR-122](ADR-122-the-agents-encrypted-buffer.md) | The agent's encrypted buffer | Proposed |
| [ADR-123](ADR-123-qc-values-from-analyzers.md) | QC values read from analyzers' messages | Proposed |
| [ADR-124](ADR-124-analyzers-on-a-serial-port.md) | Analyzers on a serial port | Proposed |
| [ADR-125](ADR-125-hl7-v2-results-over-mllp.md) | HL7 v2 results over MLLP | Proposed |
| [ADR-126](ADR-126-what-follows-a-qc-failure.md) | What follows a QC failure | Proposed |
| [ADR-127](ADR-127-analyzer-values-without-a-unit.md) | Analyzer values that come without a unit | Proposed |
| [ADR-128](ADR-128-ages-a-patient-may-be.md) | The ages a patient may be | Proposed |
| [ADR-129](ADR-129-ranges-that-leave-someone-out.md) | Ranges that leave someone out | Proposed |
| [ADR-130](ADR-130-samples-taken-at-different-times.md) | Samples taken at different times | Proposed |
| [ADR-131](ADR-131-what-a-report-says-of-each-test.md) | What a report says of each test | Proposed |
| [ADR-132](ADR-132-a-childs-consent.md) | A child's consent is their parent's or guardian's | Proposed |
| [ADR-133](ADR-133-testing-consent-withdrawn.md) | What happens when consent to testing is withdrawn | Proposed |
| [ADR-134](ADR-134-hl7-queries-and-controls.md) | HL7 analyzers that ask for their tests, and controls in older messages | Proposed |
| [ADR-135](ADR-135-what-a-bill-says-of-the-lab.md) | What a bill says of the lab | Proposed |
| [ADR-136](ADR-136-cheques-one-receipt-for-many-bills-and-tax-deducted.md) | Cheques, one receipt for many bills, and tax deducted | Proposed |
| [ADR-137](ADR-137-registers-for-the-accountant.md) | Registers for the accountant | Proposed |
| [ADR-138](ADR-138-what-support-looks-at-is-audited.md) | What our support team looks at is audited | Proposed |
| [ADR-139](ADR-139-correcting-bills-and-payments.md) | Correcting bills and payments, and closing the gaps in a day's money | Proposed |
| [ADR-140](ADR-140-changing-a-patients-mobile-numbers.md) | Changing a patient's mobile numbers | Proposed |
| [ADR-141](ADR-141-ways-back-from-a-visit-or-report-made-by-mistake.md) | Ways back from a visit or a signed report made by mistake | Proposed |
| [ADR-142](ADR-142-lists-of-what-has-still-to-be-done.md) | Lists of what has still to be done: reports to give, samples waiting, a day's visits | Proposed |
| [ADR-143](ADR-143-tests-that-come-back-from-a-reference-lab-undone.md) | Tests that come back from a reference lab undone | Proposed |
| [ADR-144](ADR-144-values-that-cannot-be-measured-and-values-of-another-sample.md) | Values that can't be measured, values of another sample, and what analyzers call things | Proposed |
| [ADR-145](ADR-145-missing-quality-control-remarks-on-samples-and-corrected-ranges.md) | Missing quality control, remarks on samples, and corrected ranges | Proposed |
| [ADR-146](ADR-146-sites-add-ons-and-failed-escalations.md) | Sites, add-ons and compliance features, and escalations that fail | Proposed |
| [ADR-147](ADR-147-what-a-bench-keeps-and-sees.md) | What the bench keeps and sees | Proposed |
| [ADR-148](ADR-148-the-front-desk-tests-packages-and-doctors.md) | The front desk: retired tests, preparation, shared package tests and doctors' details | Proposed |
| [ADR-149](ADR-149-formulas-by-age-and-sex.md) | Formulas by age and sex | Proposed |
| [ADR-150](ADR-150-what-needs-attention.md) | What needs attention, and events given up on | Proposed |
| [ADR-151](ADR-151-smaller-corrections-to-daily-work.md) | Smaller corrections: marked copies, quiet hours, names, and what stays as it is | Proposed |
| [ADR-152](ADR-152-records-stay-readable-after-a-downgrade.md) | Records stay readable after a downgrade | Accepted |
| [ADR-153](ADR-153-client-details-and-correcting-a-rate-card.md) | Whom a bill is made out to, and correcting a visit's rate card | Proposed |
| [ADR-154](ADR-154-collection-centres-and-the-lab-that-tests.md) | Collection centres and the lab that tests their samples | Proposed |
| [ADR-155](ADR-155-how-a-labs-reports-look.md) | How a lab's reports look: logo, typeface, sides and footer | Proposed |
| [ADR-156](ADR-156-clients-running-accounts-and-statements.md) | Clients' running accounts, statements and credit limits | Proposed |
| [ADR-157](ADR-157-a-signatorys-comment-on-one-report.md) | A signatory's comment on one patient's report | Proposed |
| [ADR-158](ADR-158-results-on-the-patients-page.md) | Results on the page a patient's link opens | Proposed |
| [ADR-159](ADR-159-telling-a-patient-what-their-bill-came-to.md) | Telling a patient by message what their bill came to | Proposed |
| [ADR-160](ADR-160-values-no-one-can-have.md) | Values no one can have | Proposed |
| [ADR-161](ADR-161-problems-shown-in-a-browser-tab.md) | Problems shown in a browser tab | Proposed |
