# ADR-052: Packages

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.9 (what `package` holds), §22.10 (package prices and the
  quote's packages), §22.11 (a visit holds its packages and expands them into order items) and
  §22.12 (a bill copies them). Builds on ADR-037 (the lab's tests), ADR-038 and ADR-051 (rate cards
  and quotes), ADR-039 (visits) and ADR-040 (bills)
- **Changed by:** ADR-148, under which two packages may share a test

## Context

July's billing work lists packages (guide §20.2), and guide §22.9 puts `package` in the catalogue.
Indian labs sell packages more than almost anything else: a "basic health check" of a CBC, a lipid
profile and a fasting glucose for one price, a thyroid profile, a corporate health check, a camp's
screening set. The patient and the payer see one line at one price, and the lab runs each test as
usual.

A package is commercial, not clinical. Its tests keep their own definitions, ranges and reports:
the package changes only what is ordered together and what it costs. A panel, where tests are
reported together under a heading, is a different thing and is not built here.

## Decision

**The catalogue owns packages; the lab admin keeps them.** A package has a code in the same format
as a test code, unique among the lab's packages (a package and a test may share a code, because the
desk sees which is which), a name of 1 to 80 characters, and 2 to 30 tests in the order the visit and
bill list them, each listed once. Each test must have an approved version when the package is made
or changed. Because a package is commercial, a lab admin makes and changes it with
`catalog.package.manage`, and no pathologist approves it. Staff who see the lab's tests
(`catalog.test.view`) see its packages. The code is fixed once made. A package is retired, never
deleted, and a retired package can't be ordered. A package is orderable only while it is active and
every test in it has an approved version. Each change takes the package's version as its `If-Match`,
and the audit records `catalog.package.created`, `.changed` and `.retired`.

**Prices come from each rate card, by the card's rules.** A package has a price on the walk-in card
and on any named card, set and scheduled like a test's price (ADR-038). A named card can take a
package off, as it can a test (ADR-051). A package a named card doesn't price follows the card's rule
for unlisted tests: it is refused, or charged at its walk-in price and marked so. Package prices go
in their own table beside test prices, so neither changes the other's history. Setting and taking off
a package's price writes the same audit events as a test's, with the package's id.

**A quote prices tests and packages together.** `Pricing.quote(tests, card, packages)` returns one
line for each test ordered on its own and one for each package, at its price. The quote refuses:

- a test ordered on its own that is also in a chosen package, at that test, as a duplicate;
- a package that shares a test with an earlier package, at that package, as a duplicate;
- a package that isn't orderable, or has no price at this rate;
- more than 50 tests in all, counting each package's tests, because a visit is capped at 50 items.

The desk's finder offers a package only when it overlaps no package already chosen, and choosing a
package removes the tests of it already chosen, so the desk rarely meets the duplicate errors.

**A visit expands a package into its tests, and keeps the package's price.** A visit stores each
package it was ordered with (its line, id, code, name and price) and an order item for each of the
package's tests. The tests ordered on their own come first, then each package's tests in its order.
An item of a package has no amount and points to its package's line; an item on its own has an
amount and no package. The database checks that each item has exactly one of the two. The visit's
total is the sum of its items' amounts and its packages' prices, so the price shown is the price
billed (plan §4.5). Downstream modules see each item as before: samples, results and reports don't
know about packages.

**A bill copies the visit's packages.** A bill stores each package with its line, code, name and
price, and each test line, with its amount or its package's line. The Bill of Supply shows each
package at its price with its tests beneath, and totals both.

**The rate list shows packages.** A site's printed rate list adds a packages section, listing each
package's tests by name with its walk-in price, because Clinical Establishments Rule 9(i) asks for
the rates a walk-in patient pays.

**Deferred.** Panels, whose tests are reported under one heading, came with ADR-113; a package's
name isn't printed on the report. A package of packages, and choosing tests within a package at the desk, aren't
built: no pilot lab sells them.

## Consequences

- The desk orders a health check in one step at its package price, and the lab runs its tests as
  usual.
- A package needs a price on each card that sells it, as a test does; an unpriced package on a
  refusing card can't be ordered.
- A test retired from the catalogue makes every package with it unorderable until the lab admin
  changes the package, which is the safer failure for a package sold at a fixed price.
- A bill line can now have no amount, so anything that reads bill lines must take the package's
  price into account; the bill's total already does.
