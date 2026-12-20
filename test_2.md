# Browser test 2: findings

Run on 20-12-2026 against the local stack (`./dev up`, `./gradlew :server:bootRun`), in Chrome
through the Claude in Chrome extension, after the audit fixes (uncommitted, branch
`feat/phase-0-foundation`). Signed in as `desk`, `admin`, `technologist`, `signatory` and the ops
console's `operator`. All data was synthetic: patient P00002666 "Testkit Meera Iyer", visit
MAIN-261220-0084 (urgent; DEMO-CBC, DEMO-GLUF, DEMO-CREA), samples 0000010312, 0000010320 and
0000010336, report `01a2948d-bad8-768c-8e70-0b9f78c48e79`.

## Summary

| # | Severity | Finding | Status |
|---|---|---|---|
| 1 | High (business) | A report can't be signed when its tests span two signing subjects, so a routine CBC + glucose visit has no signer | **Fixed** (co-signature, ADR-106 Proposed) |
| 2 | High | A new report can't be reached by its signatory: the queue shows only the 200 waiting longest, with no search, no urgent-first sort, and no link from the visit | **Fixed** (REQ-REPT-031) |
| 3 | Medium | The percent-discount hint still says "Rounded down to the paisa"; ADR-053 now rounds the total up to the rupee | **Fixed** |
| 4 | Medium (setup) | Overdue critical alerts escalate to no one: the page says "Overdue alerts go to no one by SMS", and an alert from 18-12 is still open | **Fixed** (warning on the page; demo contact seeded) |
| 5 | Low | The results worklist intro says "oldest first", but urgent tests now come first | **Fixed** |
| 6 | Low | Result screens show raw UCUM units (`10*3/uL`); the PDF prints `10³/µL` | **Fixed** |
| 7 | Low (setup) | The demo tenant's tests have no analyzer or QC material, so the QC gate and analyzer rules can't be tried on demo data | Left as is: by design (ADR-083); see below |
| 8 | Not a product bug | The extension's clicks and keys stopped reaching a tab after it moved between ports (sign-in on 8081 back to 8080) | Worked around with a fresh tab |

### 1. A mixed-department report has no signer (High, business)

The visit had a blood count (haematology) and glucose and creatinine (biochemistry). The demo
signatory holds MD Pathology. The signatory engine refuses the whole report:

> Demo fasting glucose is a Biochemistry test, outside the subjects of your qualifications.

That follows ADR-047 and the `in-national` rule-pack (pathology signs haematology, clinical
pathology, histopathology and cytopathology; biochemistry signs biochemistry). But a report has
exactly one signer, and nothing lets a second signatory sign the biochemistry part. Most visits
at an Indian lab mix the two (CBC with sugar, lipids, LFT or KFT), and most small labs have one
pathologist. So either:

- the lab can't release most reports; or
- each lab's pathologist must also hold MD Biochemistry, which few do.

What's needed is a decision, not only code. Options for the pathologist and owner:

- sign by section, with each department signed by someone qualified for it;
- split the report by department;
- a co-signature.

The mapping itself is marked "ours to confirm with the pilot's pathologist and legal advice" in
`rulepacks/in-national/2027.2.yaml`. The demo tenant can't show a signed mixed report either,
since it has one signatory.

### 2. The signatory can't reach a new report (High)

After the three tests were validated, the report went to Ready. Then:

- `/reports` lists 200 rows, the longest waiting first, and this report isn't among them. The
  local database holds more than 200 ready reports from end-to-end runs.
- It has no search by visit, patient or sample, and no paging.
- The visit page says only "The report isn't signed yet", with no link to the report.
- An urgent visit's report isn't sorted first, unlike the results worklist (REQ-RSLT-024).
- `GET /api/v1/reporting/reports` takes only `status`.

I reached it only by reading its id from the database and opening `/reports/{id}`. A lab that
falls behind by 200 reports loses sight of every new one, urgent ones included. This is the same
cap logged in `audit.md` section G, now seen from the signatory's side. Fix: urgent-first order,
search by visit and sample (as the worklist has), cursor paging, and a link from the visit.

### 3. Stale discount hint (Medium)

`billing.json` `newVisit…percentHint`: "1 to 100, of the visit's total. Rounded down to the
paisa." The server did the right thing: 7% of ₹650 gave a ₹45 discount (₹605 to pay), not
₹45.50. Only the hint is wrong, in English and probably Hindi too.

### 4. Escalation goes to no one (Medium, setup)

`/critical-calls` says "Overdue alerts go to no one by SMS." An alert opened on 18-12-2026 (an
end-to-end fixture) is still overdue with nobody told. The escalation contact is a lab setting,
but the demo tenant should set one so the escalation can be tried. A lab admin setting up a site
should also be warned when none is set.

### 5. Worklist intro (Low)

`results.json` `worklist.intro` says "oldest first". Since REQ-RSLT-024, urgent tests come first,
then oldest.

### 6. Raw units on screen (Low)

The result and report screens print the stored UCUM code (`10*3/uL`). `ReportFormat.unit` already
turns it into `10³/µL` for the PDF. The screens should use the same form, so staff read what the
patient reads.

### 7. Demo data can't exercise QC (Low, setup)

The demo tests are entered by hand and tied to no analyzer, so `/qc` shows only end-to-end fixture
analyzers. The QC gate and the new analyzer review rules can't be tried on demo data. Also, by
ADR-083 the gate holds analyzer results only, so a value typed by hand isn't held by an open QC
violation. Whether that's acceptable is the quality manager's call.

### 8. Extension input lost (tool, not product)

After the admin sign-in, clicks and typed keys stopped reaching the tab. The scan field stayed
empty, and the "Approve" click on a discount didn't register. Submitting the form from page script
worked, and the app answered correctly. In a new tab everything worked. Use a fresh tab after
each sign-in.

## What passed

- **Sign-in:** all four staff roles and the ops operator, with a one-time code each time.
- **Registration:** patient P00002666 registered, with age worked out from the birth date.
- **Consent at the desk:** a wrong code gets "That code is wrong… after five wrong tries, send a
  new code". The right code (from Mailpit) records the choices and sends a receipt SMS.
- **Patient privacy page (`/p/…`):** initials only ("T. M. I."). Withdrawing WhatsApp needs no
  code and shows at once. The Hindi version is complete, and the page fits a 606 px window.
- **Visit:** the doctor search ignores "Dr", tests are found by code, total ₹650. The urgent
  priority and the pregnancy question are recorded.
- **Discount:** 7% asked above the desk's limit waits for approval and blocks "Make bill". The
  admin approves it from Discounts to approve.
- **Labels and collection:** three tubes by type (serum, EDTA, fluoride), each marked collected.
- **Sample receipt:**
  - the check digit catches a mistyped ID, and the field is selected for the next scan;
  - three samples are received;
  - a repeat scan says "already received";
  - all three are accepted.
- **Urgent at the bench (REQ-RSLT-024):** the visit's three tests are at the top of the worklist
  and on the test page, each with an "Urgent" badge.
- **Results:**
  - "clotted" in a numeric field is refused ("Enter a number, such as 13.5, or a limit, such as
    <0.1");
  - haemoglobin 6.5 is flagged "Critical low";
  - creatinine 0.855 is shown as 0.86;
  - a changed value needs a reason and keeps both values;
  - two all-normal tests are validated together with "Choose the 2 normal tests".
- **Critical calls:**
  - the alert opens when the value is recorded, due in 30 minutes;
  - a reached call with its read-back closes it as "Told";
  - an unreached call is logged and keeps the alert open.
- **Call-back on correction (REQ-RSLT-023):**
  - correcting haemoglobin to 12.6 opened a call-back alert, which showed the earlier call and its
    read-back;
  - logging the call-back closed it as "Called Dr Rekha Referrer (doctor) back with the
    correction".
- **Report:**
  - Ready once every test was validated;
  - the signatory engine names each blocking test;
  - the preview PDF is returned (200, `application/pdf`, 36 KB).
- **Admin screens:** all 46 in the admin menu open with their own title, no error alert and no
  sideways scroll. "Shared PCs" makes one expected 401 (this PC isn't enrolled). The catalogue's
  "Approved 93 / Rejected 93" matches the database.
- **Desk screens:** Dues, Close my day (with cash and UPI expected), and Reports to send again
  (REQ-REPT-030, empty as expected).
- **Narrow window:** the staff app switches to a Menu button at 606 px and fits.
- **Ops console:**
  - the lab list;
  - Demo Diagnostics' plan, "Record renewal" (REQ-SAAS-012), support sessions and Lab Connect
    devices;
  - "Set up a lab".
- **Permissions:** as the signatory, these return 403 with the missing permission named:
  - staff list and staff change;
  - dues;
  - making a visit.

  An unknown report returns 404.
- **CSRF:** a write without the token is refused (403, `PLATFORM_CSRF_TOKEN_INVALID`).

## Not covered in this run

Each was blocked by finding 1 or 2, or left for time:

- signing, the signed PDF, the verification page, report delivery and links, and amendments
  (blocked by findings 1 and 2);
- making the bill and taking payment (the visit was left unbilled), refunds, advances and
  day-close submission;
- analyzer values, QC runs, rejection and recollection, storage, racks, disposal, send-outs,
  downtime and back-entry, and patient merges.

The end-to-end suite covers most of these (59 of 61 passing; see `audit.md`).

## Verification (20-12-2026)

Each finding was checked again against the code and the local database, read-only.

| # | Verdict | Evidence |
|---|---|---|
| 1 | Confirmed | `SignatoryEngine.check` blocks the report when any test's department is outside the signer's subjects. `reporting.report_version.signed_by` is one user, and no table or use case holds a second signer. The demo signatory's profile holds only MD Pathology. `SignatoryEngineTest` passes a mixed report only for a signer with both qualifications. Plan §4.3 says "only within their own specialty" and is silent on mixed reports. REQ-REPT-019 lays a report out by department but doesn't split its signing. |
| 2 | Confirmed | `ReportRepository.withStatus` orders by `updated_at, id` with a limit; the contract says "up to 200" and takes only `status`. The database has 206 ready reports at the demo lab. `report-queue-page.tsx` has no search or priority. `visit-report.tsx` has no link to the report page, and the visit page shows that section only to staff who can deliver reports. |
| 3 | Confirmed | `billing.json` line 145 in both `en` and `hi` says rounded down to the paisa. ADR-053 (revised 20-12-2026) rounds the total up to the rupee. |
| 4 | Confirmed | `results.critical_policy` holds the escalation contact; the demo seed (`server/src/dev`) sets none. One alert at the demo lab has been open since 18-12-2026. |
| 5 | Confirmed | `results.json` line 28 in both `en` and `hi` says "oldest first"; `TestResultRepository.withStatus` orders urgent first. |
| 6 | Confirmed | `test-result-page.tsx` and `report-page.tsx` print `unit` as stored. Only `ReportFormat.unit` on the server converts it, for the PDF; the web has no such function. |
| 7 | Confirmed, partly by design | The demo seed creates no analyzer or QC material. ADR-083 states that a value entered by hand records no analyzer, so the gate doesn't apply to it: a decision already made, not a defect. |
| 8 | Not a product bug | Unchanged: the same actions worked in a fresh tab. |

## Fixes (21-12-2026)

Checks after the fixes: `./gradlew check` green, `pnpm check:web` green (532 staff-web tests),
`pnpm lint:contracts` green, `./dev e2e` 61 of 61 passed. The fixes were then checked by hand in
Chrome (see "Browser re-check" below). Nothing is committed.

| # | Status | What changed | How verified |
|---|---|---|---|
| 1 | **Fixed** | Co-signature (ADR-106, Proposed; REQ-REPT-032). A signatory signs the departments within their subjects and names up to two colleagues for the rest. One PDF prints every signatory's block with their departments and carries each PAdES-B-LTA signature. The report is authorised by the last signature; until then it shows who signed and whom it waits for, sits in the co-signatory's "For my co-signature" queue, and can be cancelled with a reason. Signatures are discarded when the report changes. The rule-pack's subject-to-department mapping is unchanged. | `CoSignReportsTest` (two signatures on one PDF, each validated as long-term; cancel; changed report; either signatory may start), `SignatoryEngineTest`, staff-web tests for the chooser, progress, queue view and cancel. |
| 2 | **Fixed** | The queue lists urgent visits' reports first with an Urgent badge, says when more wait than the 200 listed, and finds any report by its visit number. The visit page links to its report for staff who send and may see reports. | `ReportsApiTest` (REQ-REPT-031), staff-web tests, and the two report journeys, which now find their report by visit number and pass with over 200 ready reports in the local database. |
| 3 | **Fixed** | The hint now says the total is rounded up to the rupee, in English and Hindi. | `discounts.test.tsx`. |
| 4 | **Fixed** | The critical calls page shows "no escalation contact" as a warning that says where to set one. The demo seed names an invented contact. | `critical-calls.test.tsx`; the local database has the contact after `loadDemoTenant`. |
| 5 | **Fixed** | Worklist intro says urgent visits first, then the oldest, in English and Hindi. | Web check. |
| 6 | **Fixed** | A shared `formatUnit` prints units as the PDF does (`10³/µL`) on the result, bench entry, critical calls, report and QC screens. The catalogue screens, where the unit is defined, and the analyzer's own unit stay as UCUM. | `format.test.ts` (10 cases), updated result and report tests, the calculations journey. |
| 7 | Not changed | Seeding a demo analyzer needs a paired Lab Connect PC, and a seeded one would show as an analyzer that never connects. The QC journeys already pair one and exercise the gate. That hand-entered values aren't held by QC is ADR-083's decision, for the quality manager to confirm. | n/a |

Left open by the fixes:

- ADR-106 is Proposed: the pilot pathologist and counsel must approve it before go-live.
- The demo lab has one signatory, so it shows "choose who co-signs" but not a second signature.
  Add a second signatory with a biochemistry qualification on the Staff screen to try it.
- A lab with one pathologist still can't sign biochemistry. That needs a second signatory or a
  rule-pack decision, which was not made here.
- Reports created before the migration are not marked urgent in the queue's order; new ones are.

## Browser re-check (21-12-2026)

Checked in Chrome through the Claude extension, as the demo signatory and the demo lab admin,
against the server running the fixed build.

| # | Screen | Seen |
|---|---|---|
| 1 | Report for `MAIN-261220-0084` (blood count, glucose, creatinine) | Signing no longer dead-ends: "Tests in Biochemistry are outside your subjects. Choose who co-signs them…", then a warning that no other signatory at the lab has a profile. The demo lab's one signatory can't show a second signature, and the browser has no DSC token, so signing itself wasn't done here; `CoSignReportsTest` covers it. |
| 2 | Reports queue | New intro (urgent first); "For my co-signature" view, empty; the notice "More reports wait than the 200 listed here…" at 200 rows. `main-261220-0084` typed in lower case found that one report, marked Urgent. As admin, the visit page shows "Open the report", which opens it. |
| 3 | Give a discount, visit `MAIN-261221-0026` | The percent hint says the total is rounded up to the rupee. The form was closed without asking for a discount. |
| 4 | Critical calls | "Overdue alerts are sent to Sunita Signatory by SMS." The alert open since 18-12 is still listed as overdue: it is test data, and escalation applies from now on. |
| 5 | Results worklist | Intro says "urgent visits first, then the oldest". |
| 6 | Test result and report pages | `10³/µL` for leucocytes and platelets. The QC page's demo data has only g/dL, so nothing there to convert. |
| — | Hindi | The new queue strings read correctly in Hindi. |

Nothing was signed, submitted or changed in the browser.

