# ADR-084: NABL symbol control

- **Status:** Proposed
- **Date:** 2026-12-21
- **Changes:** implementation guide §22.15 (what `quality` owns in Phase 1, and its API), §22.17
  (what a report prints) and §22.1 (`reporting` uses `quality`). Builds on ADR-046, ADR-066 and
  ADR-083

## Context

Plan §2, on ISO 15189:2022 and NABL 112A: "Print the NABL symbol only on tests inside the valid
scope, and disclose when a referral lab did the test." NABL's policy on the use of its symbol
(NABL 133) lets an accredited laboratory print the symbol on a report only while its accreditation
is valid and not suspended, only with its certificate number, and only when the report carries at
least one test inside its scope, with every test outside the scope marked as such. Accreditation is
granted to a laboratory at its location, so one site of a lab may hold it and another not. ADR-046
held back the accreditation number and the symbol until this control existed, because printing
either without marking the tests outside the scope breaks NABL's rules.

The symbol is NABL's, issued to each accredited laboratory for its own use. We don't ship it.

## Decision

**An accreditation per site.** A lab's quality manager or lab admin records the NABL accreditation
a site holds: its certificate number, the first and last days it is valid, and the symbol image NABL
issued to the lab, as a PNG of at most 256 KB and 2,000 pixels a side, recognised by its bytes. A
site has at most one; renewing it changes its certificate number and dates. The symbol is kept in
write-once storage as long as the reports it may print on (ADR-058), each upload under a name of its
own. Suspending it, with the reason, stops every claim at once; lifting the suspension restores
them. Every change is audited.

**The scope is a list of tests.** The accreditation names the lab's tests inside its scope. Changing
the list keeps when each test was added and removed, and by whom. A test is the unit, as the lab's
scope document names tests; a method or a sample type outside the scope is a test of its own in the
catalogue.

**What a report claims, decided when it is rendered.** `quality` offers `Accreditations`: for a
site and a day in India, the certificate number, the symbol and the tests in scope, or nothing when
the site holds no accreditation, its symbol hasn't been uploaded yet, it is suspended, or the day
is outside its dates. A report asks for
the day it is rendered, so a signed version claims what was true when it was signed, and a sign
batch made before a certificate lapsed and signed after it fails the content check (ADR-048) rather
than printing a lapsed claim. A report then:
- prints the symbol, with "Certificate No." and the number beneath it, beside the lab's name, only
  when at least one of its validated tests is in scope and done by the lab;
- marks each other test with an asterisk after its name, with a note at the end: tests marked with
  an asterisk are not in the scope of the lab's NABL accreditation;
- treats a test sent out as outside the lab's scope, whatever the list says, and names the reference
  lab that did it, as before (ADR-066);
- claims nothing, and marks nothing, when none of its tests is in scope.

A letterhead copy (ADR-077) prints the symbol in the page, beside the lab's registration, as the
running header is the stationery's. The general template moves to version 11.

**Roles and plans.** The quality manager and the lab admin manage accreditations; signatories see
them. Each LIS plan gains `quality.accreditation` in a new version; a report claims an
accreditation only for a lab whose plan includes it.

## Consequences

- No report prints the symbol or a certificate number that the accreditation doesn't support on the
  day, and the tests outside the scope are always marked.
- The lab's quality manager must check the scope list against the current scope document after each
  NABL assessment; the screen shows when each test was added.
- Where the symbol sits is fixed by the template for now; the report settings choose it when labs
  configure their templates (ADR-013).
- Still to come: the collection centres declared to NABL and recognised (NABL 111), measurement
  uncertainty, and accreditation bodies other than NABL.
- The policy's wording must be confirmed against the current issue of NABL 133 by the quality
  manager before a lab prints the symbol.
