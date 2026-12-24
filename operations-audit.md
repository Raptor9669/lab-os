# Lab OS audit: does it run a lab's day correctly?

Done on 23-12-2026 on branch `feat/phase-0-foundation`, working tree as it stood (uncommitted changes
included). It follows `audit.md`, which looked at code and business rules one module at a time. This one
follows the work: a patient, a tube, a rupee and a report, from one desk to the next, and what staff can
do when something goes wrong. No product code was changed.

**How to read the marks**

- **Reproduced**: a throwaway test, run in a copy of the project, made it happen.
- **Read**: the main session read the cited code and it does what is described. Nothing was run.
- **Reported**: a reviewer read it. The main session did not check it again.
- **Decided**: an ADR chose this. It is listed because of what it costs the lab.

Paths are under `server/src/main/kotlin/com/labos/` unless they say otherwise.

## Verdict

The normal day works: register, bill, collect, test, validate, sign, send, close the day. The money
arithmetic, numbering, permissions, range selection and signing are sound (section E).

**It is not yet operationally correct, because the abnormal day does not work.** When a test is cancelled,
a payment is typed wrong, the wrong patient is picked or a report is amended, staff meet an error, a dead
end or a silent loss. Three patterns explain most of the findings:

1. **Late additions that the older modules never heard of.** Cancelling a test (ADR-100) and rejecting an
   accepted sample (ADR-102) came after the modules around them. Only `results` and `reporting` listen for
   `OrderItemsCancelled`. Sample acceptance, the turnaround board, the analyzers' order list, recollections
   and send-outs do not. Fixes A4 and A6 of `audit.md` are therefore incomplete.
2. **Mistakes with no way back.** Mobile numbers, payments, visits on the wrong patient, send-outs and sites
   can be created and not corrected.
3. **Things that go wrong silently.** Nothing lists the report that reached nobody, the visit never billed,
   the sample never collected or the event that was given up on.

## A. Critical: fix before any real patient

| # | What happens | Correction | Mark |
|---|---|---|---|
| O1 | **A critical value's alert closes itself when the value feeds a calculated one.** Value A is entered at 25.0 with a critical limit of 20. The alert opens, the ratio is calculated, and the alert closes as "replaced". A stays critical, the board is empty, and no one is told to call. Bilirubin, LDL and globulin panels have this shape. `RecordValue.record` passes the test as it was before the new value to `Calculations`, and `CriticalAlertTracker.recorded` then sees no other critical value. The analyzer path and `RereadResults` do the same. | Evaluate the alert once, after every revision is stored, on the values as they now are. | Reproduced (the typed path); Read (the other two) |
| O2 | **A patient's mobile number can never be added, corrected or removed.** The only write to `patient_contact` is at registration (`identity/internal/db/PatientRepository.kt:96`). Reports go on their own to that number, so one wrong digit sends a patient's reports to a stranger. A record that has only an age opens by a code sent to that same number. The screen tells staff to "Add one to the record first", which they cannot do. | "Change contacts", with a reason and an audit entry, which also withdraws live links to a removed number. | Read |
| O3 | **A visit made on the wrong patient cannot be moved, and once signed cannot be undone.** `patient_id` is written once (`orders/internal/db/VisitRepository.kt:92`). Signed tests cannot be cancelled and a report cannot be voided. The wrong values stay in that person's history and print as their earlier results. | An approved "wrong patient" action: move the visit before signing; void the report, with a notice, after it. | Read |
| O4 | **An amended report reaches no one, and no one is prompted, when the first went out on paper.** "Reports to send again" needs an earlier electronic delivery (`reporting/internal/db/DeliveryRepositories.kt`, `unsent()`). Printed copies are not counted, nor is a doctor whose delivery failed while the patient's went. Plan §3.5 and REQ-REPT-015 say everyone who had it is told. | A list per recipient, prints included, closed by sending, printing or a recorded call. | Reproduced with a patient who had no electronic delivery; Read for prints and doctors |
| O5 | **A payment typed wrong cannot be corrected, and the real due disappears.** The form opens on cash with the whole due filled in. A patient pays ₹50 of ₹450 and the clerk submits ₹450. After ₹400 is given back, the bill still shows ₹450 paid and ₹0 due. The same happens for the wrong method, a card chargeback or a cheque reversed after clearing. | An approved payment reversal that raises the due again and counts in the day close. Leave the amount empty, or ask to confirm it. | Reproduced |
| O6 | **A late UPI confirmation tells staff to refund genuine money.** The gateway is slow, so the desk cancels the QR and records the UTR by hand. The confirmation then arrives and the same ₹450, with the same UTR, is listed under payments to give back as "more than due". `billing/internal/app/UpiRequests.kt` (`confirmed`) checks the amount before it checks the UTR. It matters from the day a real gateway is connected; today there is only the simulator. | Check the UTR first. The same UTR, bill and amount means the QR is paid. | Reproduced |

## B. High: fix before go-live

### Tests, samples and the bench

| # | What happens | Correction | Mark |
|---|---|---|---|
| O7 | **Cancelling one test makes its tube impossible to accept.** Acceptance answers with a server error every time, so the tube's other tests cannot be done. The only way out is a new visit, a new bill and a new prick. `specimen/internal/app/RecordStep.kt:118-132` expects every test on the tube to be live. Aliquots have the same fault, and a recollected tube carries the cancelled test forward. | Leave cancelled tests out in all three places, and let a tube with no live test be closed. | Reproduced (acceptance); Read (the rest) |
| O8 | **The turnaround board keeps cancelled tests, and tests of rejected samples, for ever.** They show as "to sign" and then overdue. The board holds 300 rows, so in time dead rows push live work off it. `analytics/internal/db/TatBoardRepository.kt:44` leaves out validated tests only. | List only tests at the bench or waiting for validation. | Reproduced |
| O9 | **One dead report stops the whole signing batch.** Cancel every test of a report that is ready and it stays "ready". Choosing it with two good reports gives a server error and nothing is signed; without it, both sign. It also counts as pending in the MIS for ever. `reporting/internal/app/TrackReports.kt` returns early when no test is left. | Close a report that has no tests left. | Reproduced |
| O10 | **An analyzer's messages page stops opening** once any result has attached to its sample by itself, as after an outage. `instruments/internal/db/InstrumentMessageRepository.kt:359` expects a person to have resolved it. | Allow "resolved by the system". | Reproduced |
| O11 | **A test sent out has no way back.** If the reference lab loses or rejects the sample, or the wrong lab was picked, it cannot be sent again (`send_out_item_once`) or returned to the bench, and it blocks rejecting the tube for its other tests. Cancelled ones stay on the "still out" list. | "Not done" and "send again" for a send-out; drop cancelled tests from the list. | Read |
| O12 | **No list of samples not collected, not received or stuck, nor of today's visits.** Samples are found only by visit or sample ID, visits only by patient. Plan §3.7 asks for a daily review. | Day lists by site and step. | Read |
| O13 | **One parameter cannot be reported "not done".** A blood count with clumped platelets cannot be validated: the server refuses any text for a numeric parameter (ADR-099), and every parameter needs a value. | A coded "not measurable" with its reason. Pathologist approves the wording. | Read |
| O14 | **A result matched to the wrong patient's sample cannot be withdrawn or moved.** Only unmatched results can be assigned. | Detach a result with a reason, before validation. | Read |
| O15 | **A value sent without a unit is flagged "normal".** REQ-RSLT-030 says it is compared with nothing. It does wait for a person to look, but a normal flag invites them to agree. | Give it no flag, as the requirement says, and correct the test that expects "normal". | Read |
| O16 | **Analyzer set-up is brittle.** The unit must match character for character, so `mIU/L` and `m[IU]/L` differ. One analyzer code serves one lab test, so fasting and post-meal glucose cannot both be mapped. | Approved unit spellings for each mapping; choose the test by what the tube ordered. | Read |
| O17 | **QC holds results only when a failed run is open.** No QC today, none ever set up or an expired lot gives no warning. | Warn, or hold, when today's QC is missing. The quality manager decides which. | Read, Decided (ADR-083) |
| O18 | **Samples lose facts the lab needs.** Rejecting a mislabelled tube leaves its aliquots running. Accepting a poor sample records no reason. A tube broken before receipt can be rejected only after a false receipt. | Warn about aliquots; "accepted with remarks", shown to the validator and on the report; a "lost or broken" reason before receipt. | Read; Reported for what the validator sees |
| O19 | **A wrongly approved range cannot be corrected for open visits**, and the results it touched are not listed. | List the affected results; allow an approved re-read. Pathologist approves. | Reported |

### Money

| # | What happens | Correction | Mark |
|---|---|---|---|
| O20 | **"Cancel bill" also cancels the tests, and the screen does not say so.** A validated test became cancelled, and billing the visit again was refused with "The visit already has a bill". Staff who cancel to fix a rate card lose finished work. | List the tests before confirming, and offer "cancel and bill again". | Reproduced. Cancelling the tests is Decided (ADR-055, ADR-100); the missing warning is not |
| O21 | **Visits never billed are on no list, and credit visits skip the hold.** `billing/internal/app/BillDues.kt` answers "on credit" before it asks whether the visit was billed. | Ask about billing first; list visits not billed and show them at day close. | Read |
| O22 | **No collection register.** The registers are bills, discounts, refunds and ageing. Accounts cannot tie the bank to the day by method, and gateway UPI and unspent advances appear in none. | A register of money received, by date, method, person and reference. | Read (the registers); Reported (gateway and advances) |
| O23 | **A due cannot be reduced or written off**, and a cancelled test stays charged on an unpaid bill. | A credit note on an unpaid bill, and an approved write-off. The CA confirms both. | Read |
| O24 | **One UPI or card payment cannot cover two bills**, such as a couple's, because its reference is taken as already used. One company transfer covers at most 200 bills. | Split one payment over several bills. | Read |

### Reports

| # | What happens | Correction | Mark |
|---|---|---|---|
| O25 | **A signed report that reaches nobody is on no list.** No consent, no mobile, a failed message or a sensitive test leaves only an audit entry. A report held for dues goes out when a payment comes, but not when the hold is turned off or consent is given later. | "Signed, not delivered", with the reason, for the desk to work through each day. | Read |
| O26 | **Amending one test withholds all of them.** While a report is amended and other tests are pending, no interim can be signed. | Allow an interim during an amendment, without the tests being corrected. | Read, Decided (ADR-076) |
| O27 | **A test found wrong after signing, and not repeatable, can never leave the report.** Signed tests cannot be cancelled and stored samples cannot be rejected. | Let an amendment withdraw a test, with its reason printed. | Read |

### Running the lab and the service

| # | What happens | Correction | Mark |
|---|---|---|---|
| O28 | **A site cannot be added, closed or renamed**, nor its state corrected; only its address, registration number and GSTIN can change. A lab's second branch needs a developer. | Site management for the operator, with the state's rule-pack re-chosen. | Read |
| O29 | **Add-ons and agreed limits cannot be granted.** Only tests call `overrideFeature` and `overrideLimit`. A newer version of the lab's own plan waits for renewal. | Console actions with a reason. | Read |
| O30 | **QC, NABL control and LIS verification depend on the plan's version.** They are plan features, though REQ-SAAS-005 says no module declares compliance as one. The latest version of every LIS plan has them, but a lab on an older version gets them only at renewal (O29). | Take them out of the plan features, or change the requirement. The owner decides. | Read |
| O31 | **A failed critical-value SMS tells nobody.** The alert is marked escalated when the message is queued, and `results` does not hear that it failed. The board still shows the alert as overdue. | Listen for the failure; try a second contact and say so on the board. | Read |

## C. Medium

**Money.** A bill cancelled later changes an earlier month's register, which shows no cancellation date
(Read). Only the person themselves can close their day, so a leaver's stays open (Read). There is no
opening float, handover or bank deposit (Reported). Refunds count in the till of the person who asked, on
the day they are approved (Read). Tax deducted that is learned of later cannot be recorded alone (Reported,
CA). B2B bills lack the client's legal name, address and GSTIN (Reported, CA).

**Reports and privacy.** Nobody is alerted when a breach is recorded or a rights request nears its limit:
the events have no listener (Read). An amendment started by mistake cannot be called off (Reported). There
is no warning before a signatory's certificate expires (Reported). One sensitive test withholds the whole
visit's report (Reported, counsel).

**Bench and samples.** The bench worklist stops at 200 tests without saying so, and has no department
filter (Read; Reported for the filter). Cancelled and rejected work still goes to analyzers (Reported by
two reviewers). LIS verification will fail for counts printed in lakhs, because it compares the printed
text with the stored value (Read). A stored sample with a pending test is a dead end (Reported). Disposal
does not check for unsigned reports or open critical alerts (Reported). The critical board shows no phone
for the doctor (Reported). eGFR cannot be calculated, as formulas have no powers, age or sex (Reported,
pathologist).

**Front desk.** Fasting and other preparation is kept in the catalogue and never shown to the desk or the
patient (Read; plan §3). Two packages that share a test cannot be on one visit (Read, Decided in ADR-052).
A lab's test cannot be retired (Read). A referring doctor's name cannot be corrected (Reported). A
phlebotomist can create a visit but cannot see its price or pick its doctor (Reported).

**Sites and the service.** A tube is labelled and tested at the visit's own site, so a collection centre
and a processing lab do not work as two sites (Read, Decided in ADR-041 and ADR-111), though the plan's
first customers have collection centres. An event that keeps failing for a day is given up on, with only a
server log (Read). A lab moved to the lowest tier can no longer open old bills and reports (Reported;
against plan §5.2). There is no "what is still missing" list for a new lab (Reported).

## D. Low

No quiet hours for messages. No warning that the same patient was registered today. Newborn names such as
"B/O" are refused. Staff names and emails cannot be corrected. Superseded PDFs print without a mark. Most
lists stop at 200 rows without saying so. Cancelling a waiting downgrade loses the renewed date. Registrations
in the MIS include cancelled visits. (All Reported.)

## E. Traced and found correct

- Amounts are whole paise; discounts, the cash limit per person per day, bill numbers and the change of
  financial year hold up, and repeating a request takes no money twice.
- Fasting and post-meal samples get separate tubes; label numbers are unique, downtime labels included.
- Ranges by age, sex and trimester, delta checks across merged records, dilutions and reflex tests.
- A batch skips a report that changed since it was shown. Dues never hold a critical value's report.
- Links lock after wrong tries and can be withdrawn. Day boundaries are in IST throughout.
- Staff see only their own sites; the last admin cannot be removed; a lab with one owner can still approve.

## F. Corrections to earlier documents

| Where | It says | In fact |
|---|---|---|
| `audit.md` A4 | Cancelling tests is fixed | Acceptance, the turnaround board and the signing batch break after it (O7, O8, O9) |
| `audit.md` A6 | Rejecting an accepted sample is fixed | Its tests stay on the turnaround board (O8) |
| `audit.md` A10 | Correcting a patient is fixed | Name, sex and birth date only; not the mobile (O2) |
| `audit.md` A12 | Never billing no longer avoids the hold | It still does on a credit rate card, and nothing lists unbilled visits (O21) |
| REQ-RSLT-009 | A critical value opens an alert | It can close itself (O1) |
| REQ-RSLT-030, ADR-127 | A value without a unit is compared with nothing | It is compared, and flagged normal (O15) |
| REQ-REPT-015 | Everyone who had the report is told | Not those with paper (O4) |
| REQ-SAAS-005 | No module declares compliance as a plan feature | QC, NABL control and LIS verification are declared so (O30) |

## G. Order of correction

1. **Faults with a clear fix and no decision to wait for:** O1, O6, O7, O8, O9, O10, O15, and the warning
   in O20. Each gets a regression test. Most have a throwaway one from this audit to start from.
2. **Ways back from a mistake:** O2, O5, O3, O11, O14, O27.
3. **Lists that stop silent losses:** O4, O25, O21, O12, O22, O31.
4. **Running the service:** O28, O29, O30.
5. **The rest of B, then C.**

Steps 2 to 4 need ADRs, because they add actions the plan does not describe in detail.

**Who must decide what**

- **Pathologist or quality manager:** O13, O17, O19, remarks on reports (O18), withdrawing a test (O27).
- **CA:** O5 (how a reversal shows), O23, tax deducted later, B2B bill details.
- **Counsel:** what a voided report tells the patient (O3), and the sensitive-test rule.
- **Owner:** O26, O30, and whether collection centres are needed for the first customers.

## H. Not covered

Real SMS, WhatsApp and UPI providers, real analyzers and real printers were not used. No lab staff were
watched at work. Load, and two people acting at the same moment, were not tested. Nine findings were
reproduced: O1, O4 to O10 and O20. The rest are from reading, so test each one as it is fixed.

## Fix log (23-12-2026)

**Built, with tests**

- **Section A and B:** O1 to O31.
- **Section C:** the money items (ADR-139, ADR-153), the bench items and eGFR formulas (ADR-147, ADR-149), the front-desk items
  (ADR-148), the attention list with certificates, breaches, rights requests and a new lab's missing set-up, events given up on
  (ADR-150), and old records on a lower plan (ADR-152).
- **Section D:** the same-day visit warning, "B/O" names, cut lists that say so (ADR-148, ADR-149), quiet hours, staff names, the
  mark on a report no longer in force and cancelled visits in the MIS (ADR-151).
- **Section F:** `audit.md`, the requirements, the guide and the older ADRs are corrected.

**Not built, and why**

- **A collection centre and its lab as two sites.** It changes which site signs, bills and is accredited, so the owner decides first.
  ADR-154 proposes how, and says how to work until then: one site for both.
- **One sensitive test withholds the whole report from WhatsApp and SMS.** Kept as it is until counsel answers (ADR-151).
- **A staff member's email can't be changed.** It is their sign-in, so they are added again with the right one (ADR-151).

**Checked on 23-12-2026, on the final code**

- The full `./gradlew check`: 1,235 tests, none failed, 3 skipped (they need Windows or a PKCS #11 library). All 346
  automated requirements are verified; 5 more are checked by a person at each release.
- `pnpm check:web` (813 tests, lint, types and the build) and `pnpm lint:contracts`.
- All 75 browser journeys and their 5 set-up steps in one run, with the project's own time limits, on a separate server and a
  database made from empty by the migrations.

The checks found faults in the fixes themselves, now corrected:

- The form for a payer's money failed whenever a bill was chosen.
- `./dev up` could no longer load the demo lab.
- The application could delete a patient's old numbers and a doctor's old name words. They are now marked or kept, never deleted.
- A visit's price could be changed without a recorded correction. The database now refuses it.
- Four buttons were read out without the words they show, and a wide table couldn't be scrolled by keyboard.

**Still to be decided:** ADR-139 to ADR-151 and ADR-153 are built with a cautious default and stay Proposed until the person each one
names agrees: the pathologist, the quality manager, the chartered accountant, counsel or the owner. ADR-154 waits for the owner.
