# ADR-051: Rate cards for schemes, companies, B2B clients and camps

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.10 (what `rate_card` and `rate_card_item` hold, and the
  quote's API), §22.11 (a visit holds the rate card it was priced on) and §22.12 (a bill copies it).
  Builds on ADR-038 (the walk-in rate card and quotes), ADR-039 (visits) and ADR-040 (bills), and
  defers ADR-038's per-site walk-in card
- **Changed by:** ADR-136, which lets a rate card be on credit; ADR-153, which has a card name its client, and a
  visit's card corrected

## Context

July starts with "Billing complete: rate cards, …" (guide §20.2). Guide §22.10 has pricing own
rate cards of five kinds: walk-in, CGHS/ECHS, corporate, B2B and camp, each effective-dated. ADR-038
built the walk-in card only, and every visit so far is priced at the walk-in rate.

A lab in India prices the same CBC differently for a CGHS or ECHS beneficiary, for a company's
employees under a health-check contract, for a clinic or hospital that sends samples (B2B), and
at a health camp. The desk chooses which price applies when the patient arrives, and the scheme
or company needs the bill to show its card and the beneficiary's or employee's number.

## Decision

**Four kinds of named card, beside the walk-in card.** A lab admin makes cards of kind `scheme`
(CGHS, ECHS and other government schemes), `corporate`, `b2b` or `camp`. Each has a name unique in
the lab whatever its case, 1 to 60 characters, and the kind is fixed once made. The walk-in card
stays as ADR-038 made it: one per lab, nameless, the default for a visit, and the only card on a
site's public rate list, because Clinical Establishments Rule 9(i) asks for the rates a walk-in
patient pays.

**A test a card doesn't price.** Each named card says what happens to a test it has no price for:
it is `refused`, so the desk can't order it on the card, or charged at its `walk_in` price, marked
on the quote so the desk sees it. A scheme's card is usually refused; a company's often falls back.

**The reference the desk notes.** A card may carry a reference label of up to 40 characters set by
the lab, such as "CGHS card number" or "Employee ID". A visit on such a card needs the reference: 1
to 40 letters, digits, spaces, dots, slashes or hyphens, starting with a letter or digit. A visit on
a card without a label, or at the walk-in rate, takes none. The reference is not checked against
any outside register; claims and beneficiary checks come with the partners module.

**Dated prices, as on the walk-in card.** A named card's prices follow ADR-038's rules: whole paise
from ₹0 to ₹10,00,000, from now or from the start of a later day within a year, each change a new
row that is never updated or deleted. On a named card a test can also be taken off, now or from a
later day: a row with no amount. The walk-in card has no withdrawals, so its rate list never loses
a test silently.

**Retired, never deleted.** A card in use is `active`; a lab admin may retire it, and make it active
again. A retired card prices no new quote or visit; visits already made keep their prices. Name,
reference label, the unlisted rule and the status change at the card's version (If-Match). Every
creation, change, retirement, price and withdrawal is audited.

**The visit and the bill keep the card as it was.** A visit records the card's id, kind and name,
its reference label and the reference the desk typed, and its items keep the card's prices, so a
renamed or retired card never changes a visit. The bill copies the kind, name, label and reference
and shows them, on screen and printed. A visit at the walk-in rate has none of these.

**Permissions.** Everyone on staff sees the cards (`pricing.rate.view`), so the desk can choose one;
only the lab admin makes and changes them (`pricing.rate.manage`). No new permission is needed.

**Deferred.** A site's own walk-in card, which ADR-038 placed in July, waits for a lab that asks for
it: the pilot charges one walk-in rate at every site. Scheme claims, beneficiary exports, B2B
accounts with credit and statements belong to the partners module and later parts of July.
Packages (ADR-052) and discounts with approval come in the next parts.

## Consequences

- The desk prices a scheme, company, B2B or camp visit without editing a price, and the bill shows
  whose card it was and the number the payer will ask for.
- The walk-in rate list is unchanged by any named card.
- A lab that wants a different walk-in rate at one site must wait for per-site walk-in cards.
- A card's prices are only as current as the admin keeps them: a refused card stops the desk from
  ordering a test it doesn't list, which is the safer failure for a scheme that pays only listed
  tests.
