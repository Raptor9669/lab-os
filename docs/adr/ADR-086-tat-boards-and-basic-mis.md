# ADR-086: TAT targets, the TAT board and basic MIS

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §22.18 (what `analytics` owns in Phase 1) and §6.1 (how
  `rpt_*` views are made and read). Builds on ADR-048, ADR-050 and ADR-076
- **Changed by:** ADR-151, which leaves out a visit whose every test was cancelled

## Context

Plan §3.2: three turnaround clocks run, transport (collected → received), lab (received →
authorised) and patient (ordered → delivered); TAT targets live in the catalogue for each test and
priority, and breaches raise alerts. Plan §3.7 asks for a daily review of unreleased reports,
samples not received and TAT breaches. Implementation guide §22.18 gives Phase 1 a TAT board and
operational MIS: daily registrations, collections by payment mode, pending reports, TAT by test and
priority, rejections, critical calls and QC violations.

The facts are spread across modules: visits and their priority in `orders`, samples and rejections
in `specimen`, test results in `results`, signed versions and deliveries in `reporting`, payments in
`billing` and QC in `quality`. Guide §6.1 lets `analytics` read only the `rpt_*` views modules
publish, and its own tables.

## Decision

**TAT targets.** The catalogue already keeps them: each test version has a routine target and an
optional urgent one, in hours, approved with the version. A test result is held to the version it
was ordered with: its urgent target when the visit is urgent and the version has one, and its
routine target otherwise. The target applies to the lab clock.

**The three clocks, per test.**
- Transport: from the sample's collection to its receipt.
- Lab: from receipt to the first signed version of the visit's report at or after the test was
  validated, final or interim: the moment the test was authorised (ADR-048, ADR-076). A version's
  signing time is in whole seconds, as its signature carries it, so the validation is taken to the
  second.
- Patient: from the visit's registration to the first delivery of its report that was sent
  (ADR-050). A report collected on paper at the desk has no delivery and isn't counted.

**Views, not projections, for now.** Each module publishes `rpt_*` views of only the columns MIS
needs, never a patient's name, number or contact. Every view is made `with (security_invoker = true)`,
so it reads as the person asking and row-level security applies; a schema guard test checks every
view in a module's schema. jOOQ generates the views' classes into `analytics`' own internal package
and leaves them out of the owning module's, so only `analytics` reads them. `analytics` owns no
tables in Phase 1 and joins the views on their IDs when asked. It builds projections (`tat_sample`, `daily_counts`) only when volume makes the views
slow; the figures stay the same.

**The TAT board.** For a site, every test accepted for testing and not yet authorised, with its priority, when
it is due (receipt plus its target) and the time left; past due it is breached, at the top. It shows
the sample ID, the visit number and the test, never the patient, and refreshes every minute. It
lists the 300 due first and says how many there are in all. In
Phase 1 the board is the alert; a message when a test breaches comes with the job scheduler's
notifications.

**Basic MIS.** For a site and up to 93 days: visits registered each day, by priority; money taken
by method, less refunds; reports pending now; for each test and priority, how many were authorised,
the median and 90th-percentile lab time, the share within target and the median transport time; the
median patient time by priority; rejections by reason; critical alerts opened, called in time,
called late and still open past due; and QC violations raised and resolved. QC violations are the
lab's, not a site's, until QC runs record their site.

**Roles and plans.** The bench, signatories, the quality manager and the lab admin see the TAT board;
the lab admin and the quality manager see MIS. Each LIS plan gains `analytics.tat` and
`analytics.mis` in a new version.

## Consequences

- Every figure is a query over rows the modules own, so it can be traced to them.
- Changing a test's targets takes a new test version, approved like any other.
- Views tie `analytics` to other modules' columns: a module that changes a view's column changes
  `analytics` in the same change (expand, migrate, contract, guide §14.3).
