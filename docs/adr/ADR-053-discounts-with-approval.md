# ADR-053: Discounts with approval

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.10 (what `discount_rule` holds) and §22.12 (a visit's
  discount, and the bill's subtotal, discount and total). Adds `Policy.roles` to the platform.
  Builds on ADR-038 and ADR-051 (rate cards), ADR-040 (bills, replacing its remark that drafts come
  with discounts) and ADR-052 (packages)

## Context

July's billing work lists discounts with approval (guide §20.2). Guide §22.10 has pricing own
`discount_rule` (limits and approvers) and must always hold that "a discount above a user's limit
needs approval". Plan §3.7 lists discounts among what the day-end close counts, and plan §4.5 has
the price shown be the price billed.

Indian labs discount all the time: for staff and their families, senior citizens, a doctor's
request, a patient who can't pay in full, or a camp. A desk that may discount anything leaks
revenue, and owners ask most of all for a limit on the desk with a senior's approval above it. An
issued bill is never edited (guide §22.12), so a discount must be settled before the bill is
issued.

## Decision

**Each billing role has a discount limit, as a percent of the visit's total.** Pricing keeps a
`discount_rule` per lab and role: the most a holder of that role may give on their own, from 0% to
100% of the visit's total. Only the roles that bill (the desk, accounts and the lab admin) have a
rule. Until the lab admin sets them, the desk and accounts may give 0% and the lab admin 100%, so
nothing is discounted without the admin's say. A user with several roles at a site has the highest
of their limits there. The lab admin sets each role's limit with `pricing.rate.manage`; the last one
set stands, and the audit records `pricing.discount-rule.set`. Everyone who sees the rates sees the
limits. A percent suits every visit size, where an amount would be too much on a small visit or too
little on a large one.

**The platform says which roles the user holds.** `Policy.roles(site)` returns the standard roles
the current user holds for a site, from the same active grants every permission check reads.
Pricing uses it for the limit, so a revoked grant lowers the limit at once.

**Billing keeps a visit's discount, settled before its bill.** The desk asks for a discount on a
visit before billing it, with `billing.discount.request`: a percent of the visit's total from 1 to
100, or an amount in paise up to the total, and a reason of 1 to 200 characters. A percent
leaves a total in whole rupees: the total is rounded up to the rupee, so the discount is never
more than asked, and no bill is left with paise that can't be paid in cash (revised 2026-12-20;
it was rounded down to the paisa). The discount keeps the visit's
total when asked. It is approved at once when it is within the requester's limit, and otherwise
waits for approval. A visit has at most one discount that is waiting or approved; to change it, the
desk withdraws it and asks again. A visit that has a bill takes no discount.

**Someone else, whose limit covers it, approves.** A staff member with `billing.discount.approve`
(accounts and the lab admin) approves a waiting discount when it is within their own limit at the
visit's site, and refuses it with a note of 1 to 200 characters. Nobody approves their own request:
a discount within the requester's own limit never waits. Approvers see the discounts waiting at
their sites, each marked when they may approve it. Approving, refusing and withdrawing take the
discount's version as `If-Match`. The audit records `billing.discount.requested` (with whether it
was approved at once), `.approved`, `.refused` and `.withdrawn`.

**The bill shows the subtotal, the discount and the total.** A visit with a waiting discount can't
be billed (BILLING_DISCOUNT_PENDING), because the bill can't change after it is issued. A visit with
an approved discount is billed with it: the bill copies the discount's amount and reason, and its
total is the visit's total less the discount. The bill shows its subtotal, the discount with its
reason, and the total. A discount isn't withdrawn once its visit is billed. Taking the discount
off a bill comes with cancellations and refunds.

**Concurrency.** Asking for a discount, withdrawing it and billing take the site's bill lock
(ADR-040), so a bill is never issued while a discount is asked for or withdrawn. A unique index keeps
one waiting or approved discount per visit.

## Consequences

- A lab gets a limit on the desk from its first day, and only the admin's approval until it sets
  limits.
- The approver's queue is a page to check, with no notification yet. Notifying approvers can come
  with the notification work.
- The day-end close (later in July) counts discounts from the bills that carry them.
- Coupons (plan §5.3) are a different thing, a code the patient brings, and are not built here.
- A discount on a single test or package, rather than on the visit, is not built here. The visit's
  total is what the desk and the patient talk about.

## Alternatives considered

- **Limits as amounts.** Rejected: an amount that suits a ₹300 visit is too little on a ₹5,000
  health check, and labs speak of percents.
- **Limits per user.** Rejected for now: roles are what labs set up, and per-user limits would need
  a screen for every staff member. A role per limit can come if labs ask.
- **Discounting an issued bill.** Rejected: an issued bill is never edited (guide §22.12, CGST Rule
  49 for the bill's number and contents).
- **A draft bill that waits for approval.** Rejected: a draft would hold a number or need a second
  numbering. The discount on the visit settles everything before a bill exists.
