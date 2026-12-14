# ADR-038: The walk-in rate card, quotes and the printed rate list

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.10 (what pricing owns in Phase 1, and how the public rate
  list is offered). Builds on ADR-037 (the lab's tests)

## Context

Iteration 1.1 (guide §20.1) needs "the walk-in rate": the price the desk charges a walk-in patient
for a CBC. Guide §22.10 has pricing own rate cards of five kinds, discount rules and price caps,
and lists three rules that always hold: the price shown is the price billed, all-inclusive (plan
§4.5); a discount above a user's limit needs approval; and each site's public rate list is always
available (Clinical Establishments Rule 9(i), which asks a lab to display the rate of every
service). Rate cards for schemes, companies, B2B clients and camps, packages and discounts come
in July (guide §20.2). Rule 9(ii) price ranges are not notified, so price caps stay empty.

## Decision

**One walk-in rate card per lab.** The slice has only the walk-in card, and it applies at every
site of the lab. A card of another kind, and a site's own walk-in card, come with July's rate
cards. The card prices the lab's tests (ADR-037), not their versions: a new version of a CBC keeps
its price. Only a test with an active version can be priced or quoted, because only it can be
ordered.

**Prices.** A price is a whole number of paise, from ₹0 to ₹10,00,000, and includes everything the
patient pays: there is no fee added later (plan §4.5). Diagnostic services are exempt from GST, so
a price has no tax part; taxable lines are billing's concern.

**Changes are dated, and never rewrite the past.** Setting a price adds a row; no row is ever
changed or deleted, and the database refuses both. A price takes effect from the moment it is set,
or from the start of a later day in IST, up to a year ahead. The price in effect at a moment is the latest row whose
start has passed; of two rows that start together, the one set later wins, which is how a
scheduled change is replaced. What a past visit was charged is kept by the visit and its bill, so
history never depends on recalculating from the card.

**Quotes.** `Pricing.quote(tests)` prices a list of tests at the walk-in rate now: one line per test,
in paise, and their total. It refuses a list with a test that can't be ordered, has no price, or
appears twice, naming each by its place in the list, so the caller can name the field of its own
request. Orders will quote when a visit is created and keep the lines, so the
price the desk showed is the price the bill charges. Staff see a quote over the API before they
create the visit.

**The rate list is printed from the staff app.** Each site's rate list is a page in the staff app
that anyone on staff can open and print: the lab and site, the date, and every orderable test with
its price, with headings and notes in English and Hindi. Printed, it is the display Rule 9(i) asks
for, and it stays available when the internet is down. A public web page for each site needs a
way to open a lab's data without signing in, which no page has yet: it comes with online booking.
Tests have no Hindi names yet, so the list names them in English.

**Who.** Everyone on staff sees the rates, so anyone can print the list; the front desk, accounts
and the lab admin get quotes; only the lab admin sets prices. Every price set is audited. Pricing is a feature of every LIS plan (`pricing.rates`).

## Consequences

- The desk has one price per test and nothing to choose, which is all the slice needs; July adds
  the choice of card.
- A price can be fixed the same day without touching what was charged earlier in it.
- Rule 9(i) asks for rates "in the local as well as in English language". Until tests have names in
  the local language, the printed list's headings are bilingual but test names are not. This is an
  open point for the owner.
- If accepted, guide §22.10 changes: Phase 1 owns `rate_card` (walk-in only) and `rate_card_item`,
  and the public rate list is printed from the staff app until online booking.
