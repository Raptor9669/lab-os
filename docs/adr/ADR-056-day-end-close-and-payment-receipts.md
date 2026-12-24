# ADR-056: Day-end close and payment receipts

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.12 (what `day_end_close` holds). Builds on ADR-040 (payments),
  ADR-053 (discounts), ADR-054 (advances and dues) and ADR-055 (refunds)
- **Changed by:** ADR-136, which keeps tax deducted out of the close and shows cheques with bank transfers; ADR-139, which adds the float, what was
  banked and handed over, and closing for someone else

## Context

Plan §3.7 lists a daily day-end close for each counter and user: cash, UPI, card, dues, refunds and
discounts, with a reason for any mismatch. The billing brief says a close holds the expected and
counted amounts and the reason for any difference, can't be finalised with an unexplained
difference, and publishes `DayEndClosed`. Guide §12.5 says the close reconciles UPI recorded by
hand. July also lists receipts.

Lab OS has no counters: staff take money at a site. Card payments come with the payment gateway.

## Decision

**Each staff member closes their own day at each site.** A close covers one person, one site and one
day in IST: the site is the counter. Whoever takes payments (`billing.payment.create`) closes their
own day, today's or an earlier one, once.

**What is expected comes from the records.** For that person, site and day:

- cash in: cash payments on the site's bills and cash advances at the site, that they received;
- UPI in: UPI payments and advances, the same way;
- cash out and UPI out: refunds at the site issued that day that they asked for, by method. The desk
  hands the money back, so a refund counts for whoever asked for it, on the day it is issued;
- expected cash is cash in less cash out, and expected UPI is UPI in less UPI out.

The close also shows the bills they issued (how many, their total, the discounts on them and what is
still due on them) and what payments from advances took, which moves no money.

**What is counted is entered.** The staff member enters the cash in the drawer and the UPI the lab's
UPI app shows for them. A difference from what is expected, either way, needs a reason of up to 200
characters; with none, the close is refused. The close keeps every figure as it was, and never
changes.

**A closed day takes no more money.** Once a person has closed a day at a site, a payment or advance
they would take there that day is refused with BILLING_DAY_CLOSED, and so is issuing a refund they
asked for there that day: it is issued, and counted, the next day.

**Supervisors see every close.** Accounts and the lab admin (`billing.close.view`) see each day's
closes at their sites, with their differences and reasons, and who took money that day without
closing.

**Payment receipts.** Each payment has a printable receipt: the lab, the site, the bill, the patient,
the amount, the method and reference, who received it, and what was paid and still due on the bill
after it. A receipt isn't numbered on its own: the bill number and the payment's time identify it,
as ADR-054 decided.

**Events and audit.** `DayEndClosed` names the close, its site, its person and its day. Audit
`billing.day-close.closed` carries the site, the day, the expected and counted amounts and whether
there was a difference.

## Consequences

- The desk's day ends with a count against the records, and every rupee short or over has a reason.
- A supervisor sees at a glance who hasn't closed and where the differences are.
- Card payments join the close as ADR-120 decides, without waiting for a payment gateway.

## Alternatives considered

- **One close per site for everyone.** Rejected: plan §3.7 closes each user, and a shared drawer
  hides whose difference it is.
- **Money taken after a close counting towards the next day.** Rejected: the day's figures would
  change after they were closed, and the close wouldn't match the day.
- **A refund counting for whoever approved it.** Rejected: the approver is often not at the counter;
  the desk that asked hands the money back.
