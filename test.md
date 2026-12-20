# Phase 1 browser test: findings

Run on 20-12-2026 against the local stack (`./dev up`, `./dev server`, built web apps), in Chrome
through the Claude in Chrome extension. Branch `feat/phase-0-foundation` at `0e132e9`. Signed in
as `desk`, `admin`, `technologist`, `signatory` and the ops console's `operator`. All data was
synthetic: patient P00002555 "Testkit Ananya Rao", visit MAIN-261220-0001, bill MAIN/2627/000643,
sample 0000009782.

## Summary

| # | Severity | Finding | Status |
|---|---|---|---|
| 1 | Patient safety (decision) | A numeric result accepts any text, which can then be validated and signed, and the PDF prints it with no flag | **Fixed**, pending approval (ADR-099) |
| 2 | High | The admin navigation runs off the screen (45 links, page 4,155 px wide) | **Fixed** |
| 3 | High | Visit test statuses never move past "In process" | **Fixed** (ADR-098) |
| 4 | High (test setup) | The demo tenant seeds no tests, rates or doctors; e2e runs fill it with fixtures | **Fixed** (seed); e2e still shares the tenant |
| 5 | Medium | Sample receipt: after a bad scan, the next scan is appended to the old value | **Fixed** |
| 6 | Low | The registration form shows an error on an untouched field after any blur | **Fixed** |
| 7 | Low | Result page says "Some values are flagged" before any value exists | **Fixed** |
| 8 | Low | "Show UPI QR" is offered when no payment gateway is connected | **Fixed** |
| 9 | Low | The Rates page renders all 1,508 rows at once | **Fixed** |
| 10 | To check by hand | Enter on Keycloak's one-time-code step clears the field and does not sign in | **Not a bug**: the extension's typing left the field empty |
| 11 | Nit | `/staff` has no document title when permission is refused | **Fixed** |

## Fixes (20-12-2026)

Fixed in the working tree on `feat/phase-0-foundation`, not committed. Each finding below ends
with a **Fixed** note saying what changed and how it was checked.

Checks run on the final code, all passing:

- `./gradlew check`: build, ktlint, detekt, architecture tests and every server test.
- `pnpm check:web`: lint, typecheck, unit tests (staff web 507, ops console 14, i18n 52, ui 8,
  api-client 9) and build. `pnpm lint:contracts`: every contract valid.
- `./dev e2e`: 61 of 61 passed (56 journeys plus the sign-in and agent setup), none skipped,
  against the restarted local server.
- In Chrome, on the restarted server: findings 2, 5, 7 (the range), 9 and 11, as noted under each.
  The rerun below covers the rest in the browser.

Two decisions need the owner and, for the first, the pathologist (both **Proposed**, in
`docs/adr/`):

- **ADR-099** (finding 1) narrows what the bench may type for a measurement. It changes clinical
  behaviour, so it needs approval before a lab goes live.
- **ADR-098** (finding 3) sets the order item status moves.

## Rerun after the fixes (20-12-2026)

The rerun was in Chrome against the restarted server running the fixed code, signed in as `desk`
and `technologist`. It used a new visit on the same synthetic patient: visit MAIN-261220-0029, bill
MAIN/2627/000652, sample 0000009966, test `DEMO-CBC`.

| # | Result in the browser |
|---|---|
| 1 | Pass. On the DEMO-CBC page, `abc` for Haemoglobin is refused by the form ("Enter a number, such as 13.5, or a limit, such as <0.1.") and by the API (`400 RESULTS_VALUE_INVALID`, `value` / `NotNumeric`). Nothing is saved. `13.0`, `7.5` and `250` are recorded and flagged Normal. |
| 2 | Pass. `desk` sees 8 links in four groups; "Close my day" no longer wraps and the user's name is not clipped. All 19 `technologist` pages load from the sidebar with the right title, the active link marked and no sideways scroll, after the fix below. |
| 3 | Pass up to validation. The visit's DEMO-CBC went Ordered → Resulted (when the last value was entered) → Technically validated (on Validate), and the visit page shows "Technically validated". Authorised, Released and Delivered need the signing token, as in the first run; server tests cover them. |
| 4 | Pass. `DEMO-CBC` is found in New visit at ₹350, and "Rekha" finds "Dr Rekha Referrer, MBBS · DEMO/0001". |
| 5 | Pass. On Sample receipt, after `0000000001` was refused, scanning `0000009966` replaced it and the sample was received. |
| 6 | Pass. On New patient, choosing Female with the name untouched shows no error; typing `7` in the name and leaving it shows "Enter the patient's name, in letters.". |
| 7 | Pass. With no values, the result page shows no flagged banner, and the ranges (12.0–15.5, 4.00–11.00, 150–450) show before entry. |
| 8 | Pass. Bill MAIN/2627/000652 offers Print bill, Cancel bill and Record payment, with no "Show UPI QR", since no gateway is connected. |
| 9 | Pass. Rates shows "Showing 50 of 1403" and "Showing 50 of 54", and the `DEMO-…` tests are found by searching. |
| 10 | Explained, not a bug. The extension's typed keys never reach the one-time-code field: right after typing, it was empty (`value: ""`), so Enter and Sign In both sent an empty code and Keycloak redrew the form. Typing a code by hand and pressing Enter submitted it: Keycloak answered "Invalid authenticator code." for an expired code. For later browser runs, fill the field with the form tool and click Sign In. |
| 11 | Pass. `/staff` as `signatory` is titled "No permission · Lab OS". |

**A regression from the new layout, found and fixed:** on Privacy notice, the version list's
"latest" badge ran 12 px past the window. The 18rem history column was always too narrow for
"Version 93, published 20-12-2026 12:16 PM latest" on one line. Before, the overflow fell into the
page margin; now that content reaches the sidebar edge, it widened the page. The history entries
now wrap (`notice-page.tsx`). Checked in Chrome: the page is 1512 px wide again, with the badge
under the date. `pnpm check:web` passes after the change, and so do the journeys that use the
page (`onboarding.spec.ts`, `privacy-kit.spec.ts`: 12 of 12, with the sign-in setup).

**The `admin` sweep (rerun after a retry):** signed in as `admin`, all 45 sidebar pages, in seven
groups (Front desk 4, Samples 8, Results and reports 4, Quality 5, Billing 7, Privacy 3, Lab setup
14), load with the right title and the active link marked. None scrolls sideways at 1512 px, and
the console shows no errors. At 820 px the Menu button opens the sidebar and closes it after every
link.

**A second sideways-scroll bug, found by that sweep and fixed:** at 820 px, Samples to recollect
was 87 px wider than the window. This was older than the new layout. The table's hidden
"Actions" header text (`sr-only`, which is absolutely positioned) was placed against the page
rather than the table's scrolling box, so it escaped the box and widened the page. The shared
`Table` in `@labos/ui` now makes its scrolling box `relative`, which fixes this for every table,
including the rack grid's hidden "Position" header. Checked by a new test in
`components.test.tsx` and `pnpm check:web`. In Chrome at 820 px, all 45 `admin` pages are now as
wide as the window.

**Not rerun:** authorising, printing and delivering a report (the signing token is needed), and
the ops console.

## Findings

### 1. A numeric result accepts any text (patient safety, needs a decision)

**Steps:** as `technologist`, open a test with a parameter that has a unit (Haemoglobin, g/dL),
choose Enter, type `abc` and save, then click Validate.

**What happens:**
- "Haemoglobin recorded." The test moves to *To validate* and the value is flagged *Not a number*.
- Validate is offered and succeeds: "Test validated."
- As `signatory`, the report says "You may sign this report: the signatory engine finds nothing in
  the way."
- The report PDF preview prints **"Haemoglobin abc"** with an empty Flag column. The *Not a number*
  flag the UI shows is lost on the PDF.

**Why:** ADR-044 makes any value that isn't a plain number *not numeric* on purpose, so that
analyzer values like `<0.1` or `***` can be kept. Hand entry uses the same rule, so free text is
accepted. `ResultRules.evaluate` (`server/.../results/internal/domain/ResultRules.kt`) and
`ValidateResults` only block validation for missing values and unit mismatches.

**Suggested:** restrict hand-typed values for a parameter with a unit to a number, or a number
preceded by a comparator (`<`, `>`, `<=`, `>=`). Print the *not numeric* flag, or a marker, on the
PDF. Consider blocking signing while a value is not numeric. This changes clinical behaviour, so
it needs the owner's and the pathologist's decision, probably as an amendment to ADR-044.

**Fixed.** Hand-typed values for a parameter with a unit must now be a number, or a number
behind `<`, `>`, `<=` or `>=` (such as `<0.1`). Anything else, such as `abc`, is refused with
`RESULTS_VALUE_INVALID` (`value` / `NotNumeric`), and the entry form says "Enter a number, such
as 13.5, or a limit, such as <0.1." before sending. Analyzer values are kept as ADR-044 has them.
Recorded as **ADR-099 (Proposed)**, with REQ-RSLT-004, the results contract and guide §22.16
updated. Checked by `ResultRulesTest` (accepted and refused values) and the result-page unit test.
**Still open, for the pathologist:** whether the PDF should mark a value behind a limit sign, and
whether an analyzer's non-numeric value may be validated at all. Both change what a signed report
shows, so ADR-099 leaves them undecided and the report prints such a value as it is.

### 2. The admin navigation runs off the screen

**Steps:** sign in as `admin` in a 1512 × 711 viewport.

**What happens:** the header is one row of 45 links. 32 of them, from "Send-outs" to "Data export",
lie beyond the right edge. `document.documentElement.scrollWidth` is 4,155 px, so the whole page
scrolls sideways and Sign out is reachable only by scrolling. `technologist` has the same problem
with fewer links.

For `desk` (8 links) the header is capped at `max-width: 1152px`. Its content is 68 px tall inside
a 57 px box: "Close my day" wraps onto three lines and "Signed in as Deepak Desk" is clipped.

**Suggested:** group the links (Front desk, Samples, Results, Reports, Quality, Billing, Privacy,
Settings) into menus or a sidebar, and keep Sign out and the language picker fixed.

**Fixed.** The header row is now a grouped sidebar: Front desk, Samples, Results and reports,
Quality, Billing, Privacy and Lab setup. One table, `web/apps/staff-web/src/app/navigation.ts`,
decides what each person sees from their permissions and the lab's plan. It is sticky and scrolls
on its own. The header keeps the lab name, language, user and Sign out. Below `lg` a Menu button
(`aria-expanded`, `aria-controls`) opens the sidebar, and it closes when a link is followed.
Checked in Chrome: at 1512 px the page's scroll width is 1512 px with Sign out on screen; at
820 px the Menu button opens and closes it. Unit tests cover the grouping, the plan and
permission rules and the menu (`navigation.test.ts`, `app.test.tsx`).

### 3. Visit test statuses never move past "In process"

**Steps:** validate both tests of visit MAIN-261220-0001, then open the visit.

**What happens:** both tests still show *In process*, also after waiting and reloading.

**Why:** `OrderItemStatus` defines Resulted, Technically validated, Authorised, Released and
Delivered, but nothing sets them. Only `OrderItemProgress.kt:18` (Ordered → In process) and
`SendOuts.kt:94` (→ Sent out) move items. So the desk never sees progress on the visit, and
`OrdersExportConfiguration` maps statuses that are never reached: the FHIR tenant export would show
every finished test as active.

**Suggested:** have orders listen to the results and reporting events (validated, authorised,
released, delivered) and move the items, as plan §3.2 describes.

**Fixed.** The suggestion above was wrong: guide §22.11 says orders listens to no downstream
events, because that would create a dependency cycle. Instead the `OrderItems` API gained one
move per step, run in the caller's transaction:
- `results` moves a test to Resulted (every value in), Technically validated, and back to Resulted
  when an amendment reopens it.
- `reporting` moves it to Authorised when a version is signed, Released when the signed report is
  queued for delivery or printed, and Delivered when a delivery is sent.

Each move names the statuses it leads from, in one table in the orders domain (`OrderItemMove`),
so a step heard twice changes nothing, and Cancelled or Sent out items stay put. Recorded as
**ADR-098 (Proposed)**, with REQ-ORDR-014 and guide §22.11. Checked by server tests that follow a
test through every status (`ResultsApiTest`, `ReportPrintTest`, `ReportAmendmentsTest`).
Visits from before the fix, such as MAIN-261220-0001, catch up at their next step; there is no
backfill, because orders can't read the other modules' tables.

### 4. The demo tenant has no catalogue of its own (test setup)

**What happens:**
- `DemoTenant.kt` loads sites, staff and 500 synthetic patients only: no tests, rates, packages or
  referring doctors.
- Every e2e run creates its fixtures in the same tenant. The walk-in rate list holds 1,453 tests
  coded `E2E…`. The rate-card picker lists 54 "Company E2E…" cards, and the only doctors are random
  e2e names. The ops console lists dozens of "Invented Diagnostics" labs, and QC has an open
  violation left by a run.
- On a new visit, searching "CBC" finds "No priced test or package matches". Manual testing and
  demos have to reuse e2e fixtures, some of them odd (a "Lipid profile" whose only parameter is
  Haemoglobin, on an EDTA tube; tests without critical limits).

**Suggested:** seed a small, clearly synthetic catalogue in the demo tenant (a few tests with
ranges and critical limits, walk-in prices, two doctors). Run e2e in its own tenant, or reset the
demo tenant before demos.

**Fixed (the seed).** `server/src/dev/kotlin/com/labos/dev/DemoCatalogue.kt` gives the demo lab:
- three tests, `DEMO-CBC`, `DEMO-GLUF` and `DEMO-CREA`, with placeholder ranges and critical
  limits whose source reads "not reviewed";
- walk-in prices of ₹350, ₹120 and ₹180;
- two invented referring doctors.

They go in through the same use cases staff use: the admin drafts and prices, the signatory
approves, the desk registers the doctors. Each piece is added only if missing, so `./dev up` can
run it every time. Already loaded into the local database; a second run adds nothing. The README
and guide §4 say what is seeded. **Not changed:** e2e runs still write their `E2E…` fixtures into
the same tenant. The README now says so and points to `./dev reset`; giving e2e a tenant of its
own is a larger change.

### 5. Sample receipt: after a bad scan, the next scan is appended

**Steps:** on Sample receipt, type `0000000001` and press Enter, then type a valid ID and press Enter.

**What happens:** the first scan is rejected ("This isn't a sample ID: a digit may be mistyped",
which is good). But the value stays in the field, focused, with the caret at the end and nothing
selected. The second scan is appended (`00000000010000009782`, 20 digits) and rejected as well. With
a barcode scanner, every scan after a bad one fails until someone clears the field.

**Suggested:** after an error, select the field's text so the next scan replaces it, as happens
after a successful scan.

**Fixed.** After a refused ID, from the check-digit or the format check, the field's text is now
selected, so the next scan replaces it. Storage had the same flaw and got the same fix: both use
`readyForNextScan` in `features/samples/scan-field.ts`. Checked in Chrome: after `0000000001` the
whole value was selected, and typing `0000009782` replaced it. Unit test in `samples.test.tsx`.

### 6. The registration form shows an error on an untouched field

**Steps:** open New patient and, without typing, change the language or click another control.

**What happens:** Full name shows "Enter the patient's name, in letters."

**Why:** the form uses `mode: 'onTouched'` (`register-page.tsx:79`) and focuses Full name on load,
so the first blur marks it touched.

**Suggested:** validate on submit, then on change, or don't count the automatic focus as touched.

**Fixed.** The field a form focuses on opening is registered with `registerOpeningField`
(`app/forms.ts`). Leaving it untouched no longer marks it as an error; once it changes, or the form
is submitted, it is validated as before. The same pattern was in the rate form (Amount) and the
privacy-notice form (Fiduciary name), and both use the helper. Unit test in
`register-page.test.tsx`.

### 7. "Some values are flagged" before any value exists

**Steps:** open a test result that has no values yet.

**What happens:** the banner "Some values are flagged. Look at each before validating this test."
shows above a table whose only row says "No value yet". The Range column also shows "—" until a
value is entered, then 12.0–15.5.

**Suggested:** show the banner only when a value is flagged, and show the range before entry.

**Fixed.** The banner now shows only when `flagged > 0`. A test with values missing still can't be
validated in a batch, but it no longer claims values are flagged. The range now shows before a
value is entered: the contract's `ParameterResult` gained `range`, the limits for the patient's sex
and age. Checked in Chrome through the API (Hb returns 12.0–15.5 with no value); server and unit
tests cover both changes.

### 8. "Show UPI QR" when no gateway is connected

**What happens:** on a bill, Show UPI QR replies "The lab has no payment gateway connected. Ask the
lab admin to connect one, or take UPI to the lab's own QR." The error is clear and carries a
reference, but the control could say so, or be hidden, before it is clicked.

**Fixed.** The Bill contract gained a required `upiQrAvailable`, true when the lab has a gateway
connected (`Payments.payee()`). The bill page hides the QR panel when it is false, unless a QR made
earlier is still waiting. REQ-BILL-015 was updated. If the gateway is disconnected while the page
is open, the existing "no payment gateway connected" message still applies. Checked by
`UpiRequestApiTest` (false before connecting, true after) and `upi-qr.test.tsx`. Not checked in
the browser: the signatory session can't view bills.

### 9. The Rates page renders every row

The walk-in rates page renders all 1,508 rows (about 98 KB of text) with no pagination. It is quick
today, but labs with large catalogues and many rate-card versions will feel it. Paginate, or show
only the search results.

**Fixed.** The rate tables show 50 rows, then a further 50 with "Show more", with "Showing 50 of
1403. Search to find one sooner." A new search starts again from the first page. The e2e rate
journeys now search for their row (`findRate`). Checked in Chrome: 50 of 1403 tests and 50 of 54
packages shown, and the three `DEMO-…` tests found. Unit test in `rates.test.tsx`.

### 10. Enter on the one-time-code step (check by hand)

On Keycloak's sign-in, Enter works on the username and password steps. On the one-time-code step,
pressing Enter with a fresh, valid code cleared the field with no error and did not sign in, three
times out of three, for `desk` and `admin`. Clicking Sign In with the next code worked every time.
The form is the stock `kc-otp-login-form` and there is no custom theme. Keycloak events are off, so
there is no server-side trace. This may come from the extension's synthetic keypress; please try
it by hand.

**Not a bug.** The rerun found the cause: the extension's typed keys never reach this field, so the
code sent was empty. By hand, Enter submits the code. No change needed; see the rerun table.

### 11. Page title when permission is refused

`/staff` opened by `desk` has the title "Lab OS". `/catalogue` in the same situation has "Test
catalogue · Lab OS". Set the page's title before the permission check.

**Fixed.** `ScreenAccess` now titles the tab when it refuses: "No permission · Lab OS" or "Not in
your plan · Lab OS", in English and Hindi. This covers every screen it guards, not only `/staff`.
Checked in Chrome (`/staff` as `signatory`) and in `staff-page.test.tsx`.

## What passed

- **Search:** by name across scripts ("Sharma" also matches शर्मा), with masked mobiles.
- **Registration:** messages for an empty form, an impossible date (31-02-2030), a short mobile and a
  bad pincode, with focus on the first error. The likely-duplicate panel ("Similar name", "Same date
  of birth", "Same mobile number") appears once name, sex and birth are given.
- **Interface language:** the Hindi interface is complete and the choice survives a reload.
- **Consent:** the notice in English and Hindi. The code SMS goes out in the notice's language and
  is caught by Mailpit. A wrong code is refused with an attempt limit; the right one records the
  choices and sends a receipt.
- **Patient privacy page (`/p/…`):** shows initials only. Withdrawing needs no code. A tampered link
  shows "This link doesn't work" with a reference.
- **Visit:** doctor search ignores a "Dr" prefix and can be driven by keyboard. Tests are found by
  code, the total is right, and the pregnancy question appears for a female patient.
- **Discount:** above the desk's limit it waits for approval and the bill is blocked; 150% is
  refused; admin approves it from Discounts to approve.
- **Bill:** a Bill of Supply numbered for the financial year (MAIN/2627/000643). The payment amount
  is prefilled with the amount due, overpayment is refused, and a part payment (₹500 of ₹945) is
  recorded with a receipt.
- **Labels and samples:** labels made, tube collected. The sample ID's check digit catches mistypes;
  the sample is received and accepted.
- **Results:** entry, flags (Low), validation.
- **Report:** the queue (Ready, Drafts, Authorised); the signatory engine's verdict; the PDF preview
  rendered by Gotenberg with letterhead and the PREVIEW / NOT SIGNED watermark.
- **QC:** an open violation with its Westgard rules (+5.00 SD, 1-2s and 1-3s), the QC gate's
  message, and the Levey-Jennings chart.
- **Permissions:** `desk` is refused on `/staff`, `/catalogue` and the matching APIs, with problem
  details (`Not permitted: catalog.test.view`); unknown routes show Page not found.
- **Admin smoke test:** all 45 navigation pages load in under 1.5 s with no console errors.
- **Ops console:** the lab list, a lab's plan and support sessions. Without an approved support
  session the operator gets 403 on patients, practitioners, reports and breaches.

## Not covered

- **Authorising and signing a report:** needs the signing helper paired with a PKCS #11 token
  (SoftHSM, or the e2e file-token helper). It is covered by `web/e2e/tests/reports.spec.ts`.
- **Label printing, analyzer results over ASTM, and printing reports:** no Lab Connect agent was
  running; the printers showed offline.
- **Critical-value calls and escalation:** the fixture tests have no critical limits.
- **Delta checks, calculations, reruns, send-outs, refunds, day close, breaches, rights requests,
  downtime back-entry, earlier-results import, the parallel run, the data export, and mobile
  layouts:** the pages loaded in the smoke test, but these flows were not exercised.
