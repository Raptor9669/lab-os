# ADR-040: Bills of Supply from visits, bill numbers, and cash and manual UPI payments

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.12 (what billing owns in iteration 1.1) and §22.3
  (`Labs`, `Sites.all`), §22.11 (orders' `Visits`). Builds on ADR-039 (visits)
- **Changed by:** ADR-135, which has a bill name its site's address, GSTIN and registration; ADR-136, which
  adds cheques and tax deducted by a payer; ADR-139, which adds a payment taken off its bill, and a bill
  made in place of another

## Context

Iteration 1.1 (guide §20.1) needs "a minimal billing (Bill of Supply, cash and manual UPI, gapless
numbers)": the desk bills the walk-in patient's visit and takes the money. Guide §22.12 has billing
own bill series, bills (Draft → Issued → Cancelled), payments, refunds, advances and the day-end
close. Guide §6.4 numbers bills per site per financial year, as `GGN1/2627/000123`: at most 16
characters of letters, digits, `-` and `/` (CGST Rule 49), with no gaps, from a counter row the
bill's own transaction locks. Guide §12.5 and plan §4.5 block cash receipts of ₹2 lakh or more.
Discounts, approvals, advances, dues, refunds, the day-end close and receipts come in July
(guide §20.2), and the payment gateway's UPI QR with the lab's own gateway account.

## Decision

**A bill per visit, issued at once.** With no discounts or approvals yet, nothing would wait in a
draft, so billing a visit issues its Bill of Supply straight away: one line per order item with the
test's code, name and the price the visit was made at, and the visit's total. A visit has at most
one bill. The bill copies the patient's ID, number and name from the visit, so it reads as the
visit does. Drafts come with discounts, and cancelling and re-billing with refunds, in July. (ADR-053
settles discounts on the visit before its bill instead, so no draft is needed.)
Orders gains `Visits.find`, for a visit's site, number, patient and items.

**The bill prefix is billing's, at most four characters.** `PREFIX/2627/000123` fits 16
characters only with a prefix of four or fewer, while a site's code may have six. Each site's
prefix is therefore billing's own: its code when the code has four characters or fewer, unless the
lab admin sets another, of one letter and up to three more letters or digits. A site whose code is
longer bills only once the admin has set its prefix. No two sites share a prefix, and a prefix is
neither another site's code, so no default can ever collide. A prefix is fixed once the site has
issued a bill, so a site's bills always read the same. This replaces the remark in the site
table's migration that the site code starts bill numbers.

**Gapless numbers per site and financial year.** The number is the prefix, the financial year
(April to March in IST) as `2627`, and the bill of the year at the site in six digits:
`GGN1/2627/000123`. A counter row per site and year, which the bill's transaction locks, gives
it, so no two bills share a number and a bill that rolls back leaves no gap, even one refused
after its number was drawn. A site's millionth bill of a year is refused rather than numbered past
16 characters. Bills at a site are issued one at a time, so a visit is never billed twice.

**Nothing about a bill or payment changes.** The database lets the application add bills, their
lines and payments, and neither change nor delete them. What has been paid, and what is due, is
the sum of the bill's payments, so the bill itself is never touched.

**Cash and manual UPI.** The desk takes cash, or records a UPI payment made to the lab's own
static QR with its UPI reference, which is 6 to 35 letters or digits and is recorded once per lab,
so the same payment is never entered twice. A payment is never more than what is due; advances
come in July. Each payment names who took it, for the day-end close.

**The cash cap.** Cash is refused when the cash for the bill, or the cash from the patient on that
day in IST, would reach ₹2 lakh, as plan §4.5 has it for one transaction, one event and one person
in a day. The visit is the event, and the patient stands for the person paying. The limit is
`labos.billing.cash-limit-rupees`, so a change in the law is a setting, not a code change. A
lock per patient holds their payments still while one is checked and recorded, so two desks can't
each take cash that together reaches the limit.

**What the bill names.** The lab's legal name, from platform's new `Labs`, and the site's name.
Rule 49 also asks for the supplier's address and GSTIN, which the platform doesn't hold yet:
they come with the lab profile, before the printed bill is used for real.

**Who.** Front desk, accounts and the lab admin bill visits, take payments and see bills, for
billing; the lab admin sets prefixes. Staff bill only visits at the sites they work at, and see
only those bills. Each bill and payment is audited, and `BillIssued` and `PaymentReceived` carry
IDs and amounts only. Bills are a feature of every LIS plan (`billing.bills`).

## Consequences

- A site with a code longer than four characters needs its prefix set before its first bill.
- Prefixes are unique across the lab, which is stricter than Rule 49's uniqueness per GST
  registration, and simpler.
- The printed Bill of Supply needs each site's address and GSTIN, and a chartered accountant's
  check of its wording and SAC code, before go-live.
- Confirm the cash cap's section of the Income-tax Act 2025 with the chartered accountant
  (guide §12.5), and the UPI references the pilot's desk sees, with the desk.
- If accepted, guide §22.12 changes: in iteration 1.1, `bill_series` without a prefix (the site's
  prefix is its own row), bills issued at once, and payments by cash and manual UPI; guide §22.3
  lists `Labs` and `Sites.all` among platform's API, and §22.11 lists `Visits` among orders'.
