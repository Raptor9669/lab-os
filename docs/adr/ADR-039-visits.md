# ADR-039: Visits: the site, the visit number, the copy of the patient, and metering

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.11 (what orders owns in iteration 1.1) and §22.3, §22.4
  (`Sites`, `UsageMeter`). Builds on ADR-037 (tests) and ADR-038 (prices)
- **Changed by:** ADR-148, which shows how to prepare for each test

## Context

Iteration 1.1 (guide §20.1) needs "the visit and its order items": the desk makes a walk-in
patient's visit for a CBC, at the price on the rate card, so billing can bill it. Guide §22.11 has
the visit hold the patient, site, visit number, priority, referring doctor and a copy of the
patient at the visit, and each item the test, with panels and packages expanded. Guide §6.4 numbers
visits per site per day, as `GGN1-271015-0042`. Each visit is metered against the plan (plan §5.2),
where going over the monthly visits is billed at ₹1 a visit, not refused. Referring doctors and
prescriptions come in July (guide §20.2), panels and packages with July's rate cards.

## Decision

**The visit names its site.** Staff sessions have no current site, and a member of staff may work
at several. The desk chooses the site for each visit, and the policy checks the permission to make
visits at that site. Staff see visits only at the sites they work at; a visit elsewhere is no
visit to them. A closed site takes no new visits. Platform gains `Sites.find`, for the site's code
and whether it is open.

**The visit number** is the site's code, the day in IST as `yyMMdd`, and the visit of the day at
the site, at least four digits: `GGN1-271015-0042`. A counter row per site and day, locked by the
visit's transaction, gives it, so no two visits share a number and one that rolls back frees it.

**A copy of the patient.** The visit copies the patient's ID, name, sex and birth date, and whether
the birth date is approximate, from identity's new `Patients.demographics`, and records whether the
patient is pregnant when the desk asks. Ranges and the report use the copy, so a later correction
to the patient's record doesn't change a visit. Identity's `Sex` moves to its public API for this.

**Items at the version and price of the moment.** The visit's tests are priced by
`Pricing.quote` at the walk-in rate in effect when the visit is made, and each item keeps the
test's active version, code and name and its price then. The price the desk was shown is the price
the bill charges, and a later price or version changes nothing ordered. An item starts as ordered;
later modules move it through plan §3.2's statuses. A test is ordered at most once per visit.

**Nothing about a visit changes.** The database lets the application add visits and items but
neither change nor delete them. Moving an item's status, from iteration 1.2, will be granted on that
column alone.

**Who.** Whoever registers patients (front desk, phlebotomist, lab admin) makes visits; everyone on
staff sees them, for care, billing and quality. Each visit is audited, and `VisitCreated` carries
IDs only. Visits are a feature of every LIS plan (`orders.visits`).

**Metering.** Each visit counts once against the lab's month in IST, in the visit's own
transaction, through platform's new `UsageMeter`, which `saas` implements with a counter per lab,
limit and month. Plans set `orders.monthly-visits`: 3,000 on Solo, 15,000 on Lab, 60,000 on Chain,
unlimited on Enterprise (set by contract) and none on Comply. The count never refuses a visit;
billing the visits above it is our own subscription billing's, in Phase 2 (plan §5.4).

## Consequences

- The desk chooses a site per visit, which the staff web remembers on the device.
- `OrderItemAdded` and `OrderItemCancelled` come with adding and cancelling items, which iteration
  1.1 doesn't need; `VisitCreated` lists the visit's items.
- If accepted, guide §22.11 changes: in iteration 1.1, `visit` and `order_item` without referring
  doctors, prescriptions, panels or send-outs; and guide §22.3 lists `Sites` among platform's API.
