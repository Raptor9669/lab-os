# ADR-046: Reports: drafts from validated results, the render model, and previews

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §22.17 (what `reporting` owns and offers before signing) and
  §22.16 (`results` offers a visit's test results). Builds on ADR-029 (the renderer and golden
  tests), ADR-039 (visits), ADR-044 (results) and ADR-045 (rule-packs and site details)
- **Changed by:** ADR-131, which prints a comment for each test and a key to the flags

## Context

Iteration 1.4 (guide §20.1) brings reporting: the CBC template, rendering, the signatory engine, DSC
signing and QR verification, then WhatsApp delivery and the patient report page. This first part
covers everything before signing. Guide §10.2 builds the render model once, with every value
formatted, so templates hold no logic; plan §3.5 and ISO 15189:2022 §7.4 list what a report must
show. Guide §22.17 starts a report from `ResultValidated` and takes it from Draft to Ready, then to
Authorised when signed.

## Decision

**One report a visit.** When a test is technically validated, `reporting` makes the visit's report
if it has none, idempotently, at the visit's site. It records only progress: how many tests the
visit has, how many are validated, and how many values of validated tests are flagged low or high.
It is a *draft* while any test waits and *ready*, with the time, once every test is validated. The
start and the change to ready are audited.

**Content is read, never copied.** The report row holds no name, number or value. Its details,
preview and, at signing, its version are assembled afresh from the visit (`orders`), the test
versions and tubes (`catalog`), the validated results (`results`' new `TestResults`), the lab and the
site with its rule-pack (`platform`). What a report showed is frozen only when it is signed: the
signed version (part 2) stores its content hash, its template ID and version, the configuration
hash and the PDF.

**The render model.** `ReportModel.of` formats every value in English, the report's legal
language: times as `dd-MM-yyyy HH:mm` in IST; the patient's age at the first collection in years,
months or days; sex; units from UCUM, with powers of ten as superscripts and `u` as `µ`; reference
intervals to the parameter's decimals, as `12.0–15.5`, `≤ x` or `≥ x`; and L or H for a value out
of range. It carries:

- the lab's name, and its legal name where it differs; the site's name and address;
- the registration number with the pack's label, where the site's pack requires one on reports;
- the patient's name, ID, age and sex, and the visit number;
- each validated test with its method, sample type and ID, collection and receipt times, and each
  value with its unit, interval and flag; the tests not yet validated, by name only.

The report names what the site must print and hasn't given (its address, or its registration
number where its pack requires one), so the lab admin can put it right before anything is signed.

**What waits.** No accreditation number or NABL symbol is printed until NABL scope control
(October), since printing either without marking the tests outside the scope breaks NABL's rules.
No referring doctor until visits record one (July). The sample type is the tube's name until the
catalogue offers the base test's SNOMED CT specimen. Units print as UCUM writes them, formatted;
Indian conventions such as lakhs per cumm need a pathologist's decision. The signatory block,
"Page x of y" with the signed footer, and the QR code come with signing.

**The general template, version 1.** One template serves every test for now, in our Gotenberg image
(ADR-029): the running header with the lab, site, address and registration; the patient block; a
section per test with a table of parameter, result, flag, unit and reference interval, out-of-range
results in bold; the tests not yet reported; a note where the signature will go; and "End of
report". A golden test compares a fixture report with the baseline a person approved.

**Previews.** A signatory, technologist or lab admin previews a report as it stands. Every page
carries a "PREVIEW · NOT SIGNED" watermark and a footer saying it is not a signed report. A preview
is rendered on request, sent with `Cache-Control: no-store`, and never stored. If the renderer is
unavailable the request fails with `REPORTING_RENDERER_UNAVAILABLE` (503) and can be retried.

**The queue and the permission.** `reporting.report.view` lets a signatory, technologist or lab
admin see the reports at the sites they work for, ready or drafts. The front desk doesn't see
reports. Each LIS plan's new version includes `reporting.reports`; reading needs no entitlement
check, and rendering does.

## Consequences

- A report always shows the current state of its results until it is signed, and nothing about the
  patient is stored twice.
- Assembling the content reads five modules, which is fine at the queue's scale; if it grows slow,
  `reporting` can keep a projection fed by events.
- A site without an address or registration number can still preview, with the gap named; signing
  (part 2) will refuse until the gap is closed.
- The template's layout and the formatting rules are shown to the pilot's pathologist with the
  slice, and the baseline image is reviewed by a person before it is relied on.
