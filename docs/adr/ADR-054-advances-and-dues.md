# ADR-054: Advances and dues

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.12 (what `advance` holds, and dues). Builds on ADR-040 (bills,
  payments and the cash limit) and ADR-053 (discounts)
- **Changed by:** ADR-139, which adds advances moved from
  a cancelled bill

## Context

July's billing work lists advances and dues (guide §20.2). Plan §3.8 says part payments and dues are
routine in Indian labs, so billing supports advances, part payments and dues collection, and plan
§3.7 has the day-end close count dues. Part payments already work: a payment is any amount up to
what is due (ADR-040). Two things are missing. A patient often pays before a bill exists: a deposit
for a home collection, for a long package booked ahead, or a lump sum from a regular patient. And
the desk needs to see who still owes what, to collect it.

An advance for a supply is acknowledged with a receipt voucher, whose number is a consecutive
serial of at most 16 characters in a series per financial year (CGST Rule 50), as a bill's is (Rule
46 and 49, guide §6.4).

## Decision

**An advance is money a patient pays before a bill, at a site.** The desk takes it with
`billing.payment.create`, by cash or by UPI recorded by hand with its reference, as a payment
(ADR-040): ₹0.01 to ₹10 lakh, a UPI reference used by no payment or advance before. It copies the
patient's number and name, as a bill copies them from the visit. Cash in an advance counts toward
the cash the patient paid that day in IST, so the limit holds across advances and payments (plan
§4.5); an advance is a transaction of its own, so it is refused at the limit too. Neither an advance
nor its application changes once recorded.

**Each advance has a receipt number of its site and financial year.** The number is the site's bill
prefix, the financial year and `A` with five digits: `GGN1/2627/A00042`, at most 16 characters
(CGST Rule 50). Its own series, from a counter row per site and year that the advance's transaction
locks, leaves no gaps, as bills' does. A site takes at most 99,999 advances a year
(BILLING_SERIES_FULL after that). Because a receipt number uses the bill prefix, a site's first
advance fixes its prefix as its first bill does. The receipt prints from the advance's screen.

**An advance pays the patient's bills, at any site.** Taking a payment against a bill by `advance`
names one of the bill's patient's advances, and takes up to what is due and what is left of the
advance. It is recorded as a payment of method `advance` with the advance's id, so the bill's paid
and due count it as any payment, and no cash changes hands, so the cash limit doesn't count it. What
is left of an advance is its amount less the payments it made; refunds of what is left come with
refunds. The patient's payments lock (ADR-040) keeps what is left true while it is spent.

**Dues are bills with something left to pay.** Staff who see bills (`billing.bill.view`) see the
bills due at their sites, oldest first, with the count and the total due, for a site or a patient.
At most 200 bills are listed at once; the count and the total cover them all. The patient's record
shows their dues and what is left of their advances.

What is left to pay on each bill is kept in `billing.bill_due`: a row added when a bill is issued
with something to pay, and lowered by each payment under the patient's payments lock. Listing and
totalling dues reads only those rows, through indexes that hold just the bills still due, instead of
adding up every bill's payments. A paid bill keeps its row at zero, since financial records are never
deleted (guide §6.1).

**Audit.** `billing.advance.received` with its number, method and amount;
`billing.payment.received` names the advance a payment came from.

## Consequences

- The desk takes a deposit for a home collection or a package booked ahead, and spends it on the
  bill when the visit comes.
- Refunding what is left of an advance comes with refunds, and the day-end close counts advances
  with payments.
- Holding a report until its bill is paid (plan §3.5) comes with the reporting work in September.

## Alternatives considered

- **Dues worked out from bills and payments on each request.** Rejected: it adds up every payment
  of every bill a site ever issued, and grows slower each day.
- **An advance as a payment on a bill not yet issued.** Rejected: a bill is issued with its visit,
  and an advance often comes before the visit exists.
- **A receipt for every payment, in a series.** Rejected: five digits a site a year can't number
  every payment of a busy lab within 16 characters, and a payment against a bill is acknowledged on
  the bill. Receipt vouchers are for advances (Rule 50).
- **Advances spent only at the site that took them.** Rejected: the money is the patient's, and a
  chain's patients use several sites.
