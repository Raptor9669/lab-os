# Lab OS audit: code and business correctness

Done on 20-12-2026 on branch `feat/phase-0-foundation`, working tree as it stood (uncommitted
changes included). Seven read-only reviews covered tenant isolation, security, money, clinical
logic, reports, privacy, and workflow with architecture. Nothing was run for the audit itself; the
build, unit tests and 61 end-to-end journeys had passed earlier the same day (see `test.md`).

**How to read the marks.** "Checked" means the main session re-read the cited code and it matches.
"Reported" means only the reviewer read it. "Expert" means the point rests on a reading of law or
clinical practice that a CA, lawyer or pathologist must confirm; legal references are from memory,
not from fetched texts.

## Verdict

The engineering foundation is sound: tenant isolation, permissions, the audit chain, money
arithmetic, report signing and module boundaries hold up, and no way was found for one lab to read
another's data. The product is **not yet correct as a business system for a live lab**. The gaps
are in what a real lab does every day (cancel a test, reject a sample late, bill a corporate,
sign a mixed report), in patient-safety edges of result handling, and in privacy duties that the
screens claim but the system does not perform. The README's "Phase 1 is built" overstates it.

## A. Blocks a pilot lab

| # | Area | Problem | Mark |
|---|---|---|---|
| A1 | Results | A value such as `>500` or `<0.1`, or analyzer text such as `HIGH`, is never compared with a range or critical limit: no flag, no critical alert, no delta check, and it can be signed in a batch. `ResultRules.evaluate` returns `NOT_NUMERIC`. ADR-099 left this open; it must be decided first. | Checked. **Fixed with a conservative rule** (F, ADR-104 Proposed): a limit value is flagged where its sign settles it; other text stays not numeric and is never signed in a batch. Needs the pathologist's approval |
| A2 | Results | A patient with no matching range gets no critical check. Sex "other" matches only ranges for any sex, and nothing requires ranges to cover every age. Potassium 7.4 raises nothing. | Checked. **Fixed with a conservative rule** (F, ADR-104 Proposed): such a value is still held to the tightest critical limits of the ranges that might apply. Ranges covering every age and sex are still not required |
| A3 | Reports | One signatory must cover every test of the visit, and rule-pack `in-national/2027.3` lets MD Pathology sign only haematology, clinical pathology, histopathology and cytopathology. A CBC + LFT + culture visit can never be signed; a single-pathologist lab can sign no biochemistry. No serology or molecular department; DCP holders cannot sign. | Checked (code); Expert (the rule) |
| A4 | Orders | A test or visit cannot be cancelled or added to. `CANCELLED` is never set and `BillCancelled` has no listener. A visit with one test that will never be done can never get a final report; a refunded bill's tests still run. | Checked. **Fixed** (section F) |
| A5 | Results | A validated test cannot go back to the bench before signing. The only reopen is through amending a signed report, so a known-wrong version must be signed (and may auto-deliver) to fix a typo. | Checked. **Fixed** (section F) |
| A6 | Samples | An accepted sample cannot be rejected (`Rejections.kt`), though haemolysis and clots are mostly found after acceptance. No rejection record, no recollection. | Checked. **Fixed** (section F) |
| A7 | QC | A QC violation can be resolved after any later non-rejected run of the same analyzer and test, even one without the failed parameter (`QcRunRepository.passedAfter`). | Checked. **Fixed** (section F) |
| A8 | Results | A later analyzer upload becomes the current value over a hand-entered correction or dilution, and can then look normal and be batch-validated. | Checked. **Fixed** (section F) |
| A9 | Reports | While a signed report is being amended, the patient's link and the verification page still serve the old version as current. | Checked. **Fixed** (section F) |
| A10 | Identity | A patient's name, sex or birth date cannot be corrected (only email). Ranges are chosen from sex and age. | Checked. **Fixed** (section F) |
| A11 | Identity | A wrong merge prints another person's earlier results on a signed report; merging has no sex or birth-date guard, and unmerging lists no affected reports. | Checked (code path). **Guard fixed** (section F); the list of affected reports is still open |
| A12 | Billing | Hold-for-dues is bypassed by never billing a visit or by cancelling its bill (`DueRepository.dueOn` returns zero). | Checked. **Fixed** (section F) |
| A13 | Billing | Credit payers cannot settle: no NEFT, card or cheque, no TDS, no credit account; with the dues hold on, every corporate or scheme report is held. | Checked (payment methods); Reported (rest) |
| A14 | Billing | The Bill of Supply lacks supplier address, GSTIN and a signature statement, and nothing taxable can be billed. | Reported; Expert (CA) |
| A15 | Privacy | The core testing purpose is a consent tick-box nothing acts on; withdrawing it tells the patient processing stopped when it has not. | Checked (code); Expert (legal ground) |
| A16 | Privacy | Children and guardians are not modelled; a child's consent is recorded as their own. | Checked (no guardian model); Expert |
| A17 | Privacy | The breach register marks "tell each affected patient" done when the first patient is added, and counts queued messages as told (`Breach.kt`). | Checked. **Fixed** (section F) |
| A18 | Platform | A failed event listener is retried only at server restart. A lost "sample accepted" event leaves tests off the worklist; a lost payment event leaves a paid bill unpaid. | Checked (config). **Fixed** (section F) |
| A19 | Platform | Only test doubles exist for SMS, WhatsApp and the UPI gateway; files, audit anchors and keys are local folders. No production infrastructure code. | Reported |

## B. Fix before go-live

**Tenant isolation and security**
- Row-level security is enabled but not forced, and nothing at start checks the database role. A
  wrong production credential silently turns isolation off. *Checked.* **Fixed** (F): the server
  refuses to start as a role that bypasses or owns the policies.
- Forwarded headers are trusted from any client (`forward-headers-strategy: framework`): rate
  limits on public pages can be evaded, and the ops console chain can be reached through the staff
  host. Needs a live test behind the real proxy. *Checked (config).*
- The critical-alert board shows sensitive tests' values to lab admins and support sessions with
  no "viewed" audit (`CriticalCalls.board`). *Checked.* **Fixed** (F).
- PostgreSQL error details may put row values in logs (`logServerErrorDetail` not set). *Reported.*
  **Fixed** (F).
- A lab admin can grant themselves any role; a suspended lab's sessions keep working; the tenant
  export gives the admin every sensitive result unprotected; reads of patient data by support are
  not audited. *Reported.* **Not fixed: owner's decisions.** Checked: the self-grant is real, and
  is audited under the admin's name; refusing it would leave a one-admin lab, where the owner is
  also the pathologist, unable to make its signatory. Nothing suspends a lab at all: the status
  exists and no use case sets or checks it, which belongs with the unpaid-term policy below.
- The date-of-birth check on a report link resets every hour, allowing thousands of guesses over a
  90-day link, and no link can be revoked. *Checked.* **Fixed** (F): the third lock closes the
  link, and the desk can withdraw a link.
- The guide's "tenant A creates, tenant B gets 404" test per endpoint is missing in six modules.
  *Reported.*

**Clinical**
- When QC fails, nothing lists results already released since the last good run. *Reported.*
- 4-1s and 10x counters never restart after corrective action. *Checked:* true, the rules read
  the last values whatever happened between. **Not fixed: the quality manager's decision.** The
  corrective action is recorded only after a passing run, so nothing marks where to restart; and
  restarting at the rejected run would let a plain rerun pass a shift that is still there. The
  fix is a change to the QC flow (record the action first, count from it), which ADR-083's
  approver decides.
- A late analyzer result after validation is dropped with a log line. *Checked.* **Fixed** (F).
- Delta checks ignore merged patient records (`DeltaChecks` uses one patient id). *Checked.*
  **Fixed** (F).
- An estimated birth date (year only) silently drives day-level ranges for infants. *Reported.*
- Two analyzer results for one parameter are applied in a race; the ASTM result status is
  ignored; a blank analyzer unit is assumed correct. *Checked:* the two are applied one at a
  time, but in the order heard, which nothing promises; the status was kept by instruments and
  ignored by results. **Both fixed** (F): each makes the test one to validate on its own.
  **Open:** a value sent with no unit is still taken to be in the test's unit. Flagging each
  would end batch validation for every analyzer that sends none, so it is the lab's decision:
  vouch for the unit on the mapping, or review each value.
- After a critical value is called and then corrected to normal, nothing prompts a call back.
  *Checked.* **Fixed** (F, ADR-105 Proposed).

**Reports**
- An amended sensitive or held report is silently not re-sent. *Checked:* withholding it is the
  plan's rule (no automatic send of a sensitive report, ADR-073); nothing told the desk.
  **Fixed** (F): the desk has a list of them.
- The verification page mislabels interim and final versions. *Checked:* an amended interim said
  "current version" and not that tests were still to come. **Fixed** (F).
- Report content gaps against ISO 15189 7.4.1.6: no per-test comment, sample type prints the
  tube, no patient identification on later pages of a letterhead copy, no flag legend. *Reported.*
- The signing helper signs whatever bytes the server sends with the signatory's personal DSC.
  *Reported.*
- Order item statuses (ADR-098, added today). **Two fixed the same day:** a sent-out test whose
  values were typed before its report's receipt stuck at "Sent out" or "Result received" (Result
  now leads from Sent out); and signing marked every validated test Authorised, not only those in
  the signed version (it now takes the tests from the content that was signed). Covered by
  `OrderItemMoveTest` and the signing, interim, amendment and send-out tests. **Still open:**
  "Delivered" is set by a doctor's copy alone, and "Released" by a print that later fails.
  **Both fixed** (F).

**Money**
- No rounding rule: a ₹283.05 bill cannot be settled in cash and can hold the report. *Checked.*
  **Fixed** (F): a percent discount leaves a total in whole rupees.
- A subscription never renews or expires; after the first term every downgrade is immediate.
  *Checked.* **Renewal fixed** (F). What a lab loses when its term ends unpaid is the owner's
  decision and is not built.
- A gateway payment can be acknowledged but not applied (lock-order inversion, tied to A18);
  unmatched gateway money has no worklist. *Checked.* **Lock order fixed** (F); with A18 the
  event is also retried. **Still open:** a list of unmatched gateway payments to refund. Each is
  audited and logged, and the desk is told when its QR closes, and nothing lists them later.
- Part-paid bills cannot be reduced; refund method is unconstrained; closing the day early is
  irreversible; the cash cap can be passed through advances; no accountant reports (bill
  register, discount and refund registers, dues ageing). *Reported.*

**Privacy**
- An erasure request can be closed "completed" though nothing can be erased; no retention engine
  exists and the retention schedule is unconfirmed. *Reported.*
- The generated record of processing claims per-lab encryption at rest, access logging and
  erasure that the build does not have. *Checked.* **Fixed** (F): it now claims only what is
  built. Counsel still confirms it.
- Consent does not follow a merge; recollection messages depend on report-channel consent.
  *Checked:* ADR-059 keeps a consent on the record it was given on, by decision; the fault was
  that a withdrawal on one record left the other record's older consent standing. **Fixed** (F):
  a withdrawal counts for the person. Which consent a recollection message needs is counsel's
  decision and is as it was.

**Workflow and documents**
- One sample per tube type: fasting and post-prandial glucose share one sample and one time.
- Disposal ignores pending tests; no biomedical-waste register; back-entry can duplicate a paper
  visit and loses the collector; urgent priority shows nowhere at the bench. **Disposal and
  urgent priority fixed** (F), and a paper bill number is back-entered once at a site (F). Open:
  the waste register; a back-entered sample records who typed it, not who collected it; and a
  paper visit entered twice without its number is caught only by the lab admin's review.
- README: "Phase 1 is built" and "decisions since ADR-068 are Proposed" are both wrong; 78 of 99
  ADRs are Proposed and the code depends on all of them. *All Reported.* **README fixed** (F); it
  is now 84 of 105.

## C. Found sound

- **Tenancy:** all 128 tenant tables have `tenant_id` and the policy; the 10 others are the
  documented global tables. The tenant is set per transaction and fails closed. No bypass path.
- **Security:** permissions enforced at HTTP and use-case level with site scoping; audit written
  in the same transaction and append-only; idempotent creates; hardened sessions; hashed tokens
  and codes; signed webhooks; no SQL built from strings; no secrets in main code.
- **Money:** integer paise throughout; gapless bill numbers per financial year in IST; immutable
  bills and payments; overpayment, refund and discount limits; self-approval refused; the
  platform never holds a lab's money; no doctor commissions.
- **Clinical:** range boundaries, rounding, dilution arithmetic, a safe formula evaluator,
  immutable revisions, no auto-validation, correct Westgard maths, careful analyzer matching.
- **Reports:** nothing is marked signed without a verified PAdES signature; certificate checks;
  signed files hash-checked on every read; NABL symbol logic; the public page shows no values.
- **Privacy:** append-only consent ledger tied to the exact notice; well-controlled codes, patient
  pages and support sessions.
- **Architecture:** module boundaries hold, no AI/ML, state rules in rule-packs, IST for business
  dates, transactional events. 219 of 228 requirements have a verifying test; the other 9 are
  manual drills, performance and one inspection item.

## D. Needs an expert's decision

- **Pathologist:** A1, A2, A3; whether a value equal to a critical limit is critical; flags on
  rounded values; QC counter restart; formulas with validity conditions (LDL with high
  triglycerides). Every clinical ADR is still Proposed, against the project's own rule.
- **CA:** which supplies are taxable; Bill of Supply wording and SAC; TDS; the cash-cap section;
  PAN above ₹2 lakh; whether paper downtime bills are the tax documents.
- **Lawyer:** the legal ground for core testing; children's consent; consent proved by a
  relative's phone; when the lab's breach clock starts; withholding reports for dues; HIV report
  delivery; PCPNDT tests (not modelled, so bar them by contract until built).

## E. Not covered

- Nothing was executed for the audit: the race findings and the header findings need live tests.
- No production infrastructure exists to review (database roles, S3, KMS, load balancer).
- The security review sampled the 16 modules by highest-risk use case; it was not exhaustive.
- The web client, Keycloak realm settings and real analyzer traffic were not audited.
- "Reported" items were not re-read by the main session; treat them as leads until checked.

## F. Fix log

Fixes made after the audit, on the same branch, uncommitted. "Verified" names the automated tests
that cover the fix; every one was run and passed, with `ktlint`, `detekt`, the module-boundary
and architecture tests, and `pnpm check:web`. The end-to-end journeys were run last, on
the migrated local database: 59 of 61 passed, and the two that failed could not find their new
report in a queue already holding 205 (section G), a limit of the local data and of the queue,
not of a fix. New behaviour that an accepted ADR did not already
decide is written as a **Proposed** ADR and still needs the owner's or a pathologist's approval:
ADR-100, ADR-101, ADR-102, ADR-103, ADR-104, ADR-105. ADR-050, ADR-053, ADR-059, ADR-072 and
ADR-092, themselves Proposed, were revised.

| # | What changed | Verified by |
|---|---|---|
| A4 | A visit's tests are cancelled with a reason (`POST /orders/visits/{id}/test-cancellations`, "Cancel tests" on the visit). A test with all its values needs `orders.visit.cancel-resulted-tests` (lab admin, signatory); a test a signed report carries or has carried is refused. Results marks the test's result Cancelled, the report counts only the tests still to be done, a later bill leaves cancelled tests out, and cancelling a bill cancels the visit's unreported tests. Adding a test is a new visit. ADR-100. | `TestCancellationApiTest`, `visits.test.tsx` |
| A5 | A validated test goes back to the bench before signing, with a reason the bench sees (`POST /reporting/reports/{id}/test-returns`, "Send tests back" on the report). The report is recounted in the same transaction, so a signing under way fails. Refused once a signed version is in force: amend. An amendment's reason is now shown at the bench too. ADR-101. | `TestReturnsTest`, `ReportAmendmentsTest`, `reports.test.tsx`, `results.test.tsx` |
| A6 | An accepted sample is rejected while its tests are at the bench. Its tests go back to Ordered, its unfinished results are set aside as "Sample rejected" with their values, the recollected sample gets new results, and a late analyzer value for the rejected tube is ignored. Refused when a test is sent out, validated or reported, and for stored samples. ADR-102 (changes ADR-063). | `RejectedSampleTest`, `AnalyzerValuesTest`, `RejectionApiTest`, `rejections.test.tsx` |
| A7 | A QC violation is resolved only by a later passing run that covers each parameter and level that failed. | `QcApiTest` |
| A8 | An analyzer value arriving after a hand-entered one marks the test for individual review, so it is never batch-validated unseen; the screen says so. | `AnalyzerValuesTest`, `results.test.tsx` |
| A9 | While a signed report is amended, its link and verification page say it is being corrected and serve no version. | `ReportAmendmentsTest` |
| A10 | The desk or lab admin corrects a record's name, sex or birth date with a reason (`PUT /identity/patients/{id}/identity`, "Correct name, sex or birth date" on the patient's page); the record keeps what it said before. Each of the record's visits takes the correction. A test not yet validated is read again at once against the corrected sex and age, each value that reads differently as a new revision. A validated test is never changed: it says so, its report is refused for signing, and it is read again when staff send it back or a signatory amends. ADR-103. | `PatientCorrectionApiTest`, `PatientCorrectionTest`, `patient-page.test.tsx`, `results.test.tsx` |
| A11 | A merge is refused when the records differ in sex or birth date (same date when both are exact, otherwise years at most one apart); the supervisor corrects the wrong record first. ADR-103. **Not done:** listing the signed reports an undone merge leaves behind. | `PatientCorrectionApiTest`, `PatientMergeApiTest` |
| A12 | With hold-for-dues on, a visit with no bill or a cancelled bill is held too, and the screen says which. ADR-072 revised: a lab that holds must bill every visit. | `ReportDeliveryTest`, `delivery.test.tsx` |
| A17 | "Tell each affected patient" is done only when every patient added was sent a message that went, or was recorded as told another way; queued messages no longer count. | `BreachPatientsTest`, `BreachRegisterApiTest` |
| A18 | A recurring job redelivers failed and stale event deliveries every minute and gives up, loudly, after 24 hours. | `TenantEventsTest` |
| A1, A2 | A value behind a limit sign (`>500`) is flagged low, high or critical where every value the sign allows is beyond that limit, and opens a critical alert; a patient no one range applies to is compared with the tightest critical limits of the ranges for their age (or all, when none is for that age). A report with a value compared with no range is never signed in a batch. ADR-104 (Proposed). | `ResultRulesTest` (2 new), `CriticalAlertsApiTest` (1 new), `ReportModelTest` (1 new) |
| B | A percent discount is rounded so the total left is in whole rupees, rounded up, so the discount is never more than asked (ADR-053 revised). An amount discount and a lab's own prices are kept as entered. | `DiscountTermsTest`, `DiscountApiTest`, `discount-terms.test.ts` |
| B | Our team records a lab's renewal from the ops console (`PUT /ops/v1/saas/labs/{id}/renewal`), which moves the end of its term on; a downgrade waiting for the renewal still starts then, and a later one waits for the new term's end. The console says when a term has ended. | `SubscriptionsTest`, `LabsApiTest`, `lab-page.test.tsx` (ops console) |
| B | A report link's third lock since it last opened closes it for good (15 wrong tries at most, where it was 5 an hour for the link's life), and the page says to ask the lab. The desk withdraws a link it sent (`PUT …/deliveries/{id}/withdrawal`): it opens nothing from then on, and an amended report no longer follows it. | `DeliveryRulesTest`, `ReportDeliveryTest` (lock; withdrawal, REQ-REPT-029), `delivery.test.tsx` |
| B | A critical value someone was told of, then replaced by one that isn't critical, opens an alert for a call back, with the earlier calls, which only a call closes. ADR-105 (Proposed). | `CriticalAlertsApiTest` (REQ-RSLT-023), `critical-calls.test.tsx` |
| B | An urgent visit's tests are marked on the results worklist and the test's page, and listed first (`results.test_result.urgent`, copied at intake). | `ResultsApiTest` (REQ-RSLT-024), `results.test.tsx` |
| B | An amended or final report that went to no one who had the earlier version (held for dues, sensitive, or no one left to send to) is listed for the desk under "Reports to send again" (`GET /reporting/unsent-versions`), and its visit says so, until it is sent or the earlier links are withdrawn. | `ReportAmendmentsTest` (REQ-REPT-030), `delivery.test.tsx` |
| B | An analyzer's value sent with a result status other than final or correction (kept in `result_revision.analyzer_status`), and a parameter analyzers sent more than one value, make the test one to validate on its own; the screen says why. | `AnalyzerValuesTest` (REQ-RSLT-025), `results.test.tsx` |
| B | After a merge, a record's consent to a purpose doesn't hold once another record of the same person withdrew that purpose later than it was given (`Consents.has`); a consent given after the withdrawal holds. ADR-059 revised. The consent screen still shows each record's own consents. | `WithdrawalApiTest` (REQ-CONS-012) |
| B | A back-entered visit whose paper bill number was already entered at the site is refused at the field (`visit_back_entry.site_id`, unique with the number). | `BackEntryApiTest` (REQ-ORDR-017), `back-entry.test.tsx` |
| B | A sample isn't disposed of while a test on it is still to validate (`SPECIMEN_TESTS_PENDING`): the bench finishes the test or rejects the sample. Asked of results through `AcceptedSampleWork`. | `StorageApiTest`; the storage journey in `samples.spec.ts` now validates first |
| B | Confirming a gateway payment locks the payer, then the QR, as making a QR does; the other order could deadlock with it. | `./gradlew check` (the UPI suites); no test forces the race |
| B | The verification page says an amended interim is an interim. | `VerifiedStatusTest` |
| B | The record of processing (`consent/processing.yaml`) lists only safeguards the build has; the README says the build is not pilot-ready and that most decisions are Proposed. | Read through; `./gradlew check` |
| B | Server refuses to start under a database role that bypasses row-level security. | `TenantIsolationCheckTest` |
| B | Critical board hides a sensitive test's values from staff without `results.result.view-sensitive`. | `CriticalAlertsApiTest` |
| B | PostgreSQL error details (row values) are kept out of logs. | `DatabaseErrorDetailTest` |
| B | A late analyzer value after validation is kept beside the validated one and audited, never applied. Shown on the test's screen only. | `AnalyzerValuesTest` |
| B | Delta checks use every record of a merged patient. | `DeltaChecksApiTest` |
| B | "Released" is set when a print completes, not when it is queued; a doctor's copy alone no longer marks tests "Delivered". | `ReportPrintTest`, `DoctorCopyTest` |

**Known limits of these fixes.** A critical alert opened by a value that is later set aside
(sample rejected) or whose test is cancelled stays open until a call is logged: whether it should
close on its own is a pathologist's decision. A collected tube of a cancelled test stays in the
specimen lists until it is received or disposed of. A stored sample cannot be rejected. After a
patient's record is corrected, signed reports and bills keep the earlier details: nothing lists
the signed reports to amend, and a visit made under a merged duplicate keeps the duplicate's
details.

## G. Still open after the fixes

Nothing here was changed in code. Each needs a decision or a thing the code cannot supply.

**Blocks a pilot (section A)**
- **A3, signatory rule.** Which qualification signs which department, and whether a visit's
  report may carry more than one signatory, is the rule-pack's content: a pathologist and the
  state rules decide it.
- **A13, credit payers.** NEFT, card and cheque, TDS and a credit account are a billing design
  the CA shapes (what a receipt and a TDS entry must say).
- **A14, Bill of Supply.** Its wording, GSTIN and SAC, and whether anything is taxable: the CA.
- **A15, A16, consent.** The legal ground for core testing, and children and guardians: counsel.
- **A19, production.** Real SMS, WhatsApp and UPI providers, object storage, key management and
  the audit anchor's store need accounts, contracts and infrastructure.

**Owner's decisions**
- What a lab loses when its term ends unpaid, and suspending a lab at all.
- Whether a lab admin may grant themselves a role; who may export sensitive results; whether
  support's reads of patient data are audited one by one.
- Approval of the Proposed ADRs: 84 of 105, and the code depends on all of them.

**Pathologist or quality manager**
- QC: restarting 4-1s and 10x after corrective action (needs the action recorded before the
  passing run), and a list of results released since the last good run when QC fails.
- A year-only birth date used for day-level ranges in infants; a value equal to a critical
  limit; an analyzer value sent with no unit; ranges that must cover every age and sex before a
  test is approved.
- Report content against ISO 15189 7.4.1.6 (per-test comment, sample type, patient
  identification on later pages of a letterhead copy, a flag legend): each changes the signed,
  versioned template.
- One sample per tube type (fasting and post-prandial glucose).

**CA**
- Part-paid bills that cannot be reduced, the refund method, reopening a closed day, the cash
  cap against advances, and the accountant's registers (bills, discounts, refunds, dues ageing).
- The rounding rule of ADR-053, as revised here.

**Counsel**
- Erasure against the retention schedule, and a retention engine; which consent a recollection
  message needs; the record of processing as now worded.

**Found while verifying**
- The report queue lists the 200 reports waiting longest and has no search, so with more than
  200 ready at a site a new report cannot be reached from the queue (only from its visit). The
  local database reached 205 after repeated end-to-end runs, which is why two report journeys
  fail there. The results worklist has the same cap, with a search by sample ID (REQ-RSLT-014).
  **Fixed on 21-12-2026** (REQ-REPT-031): the queue lists urgent reports first, says when more
  wait, and finds a report by its visit number; the end-to-end run is 61 of 61.

**Engineering, not done in this pass**
- A list of gateway payments that matched no bill, to refund (each is audited and logged).
- The signing helper signs the bytes the server sends: it should show or check what it signs.
- Forwarded headers trusted from any client: set and test behind the real proxy.
- The "another lab gets 404" test for each endpoint, missing in six modules.
- The biomedical-waste register; who collected a back-entered sample; the signed reports an
  undone merge or a corrected record leaves to amend; the consent screen showing a withdrawal
  made on a merged record.
