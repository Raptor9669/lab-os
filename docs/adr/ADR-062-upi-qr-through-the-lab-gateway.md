# ADR-062: A UPI QR for the exact amount, through the lab's own payment gateway

- **Status:** Proposed
- **Date:** 2026-12-18
- **Changes:** implementation guide §12.5 (how the desk's QR is paid), §22.5 (`payment_account`,
  `payment_request`, `webhook_inbox`), §22.12 (`upi_request`, the `upi-gateway` method).
  Requirements REQ-INTG-003, REQ-BILL-015 and REQ-BILL-016. Builds on ADR-040, ADR-054, ADR-056 and ADR-061
- **Changed by:** ADR-136, which makes no UPI QR while a cheque for the bill waits

## Context

Guide §12.5: the lab is the merchant and connects its own payment-gateway account, whose keys are
stored encrypted with the tenant's keys; money goes straight to the lab. At the desk a dynamic UPI
QR for the exact amount is shown on screen and can be printed, and the gateway's webhook marks the
bill paid. Guide §22.5: every webhook is verified and processed at most once, and no outbound call
happens inside a user's transaction except an idempotent payment request. The pilot hasn't chosen
its gateway (plan §14), so the first adapter is a simulator.

## Decision

**`integration` keeps the lab's gateway account,** one connected at a time, and is the only module
that talks to gateways. The lab admin connects it with the provider, the lab's UPI ID and payee
name, and the provider's secrets, which are sealed for that row with the lab's keyset (ADR-061) and
never shown again. Connecting again replaces the account; an account replaced or disconnected
still verifies the webhooks of QRs made under it, since their money may yet arrive. Only the
providers the environment enables can be connected: the simulator in development and tests, none
in production until a real gateway's adapter is written.

**The `Payments` port** asks the lab's gateway for a UPI payment of an exact amount, with the
caller's reference, and returns its `upi://pay` link and when it expires (15 minutes), which the
desk shows as a QR; it can cancel one too. The request is idempotent at the gateway (its reference
is the order's receipt), so it may run inside the caller's transaction.

**Webhooks** arrive at `/webhooks/payments/<reference>`, the reference naming the lab and its
account ([TenantReference], as public pages do), outside the staff API: stateless, with no session
or CSRF token, and run as the system. The account's adapter verifies the signature before anything
is read; the event's ID goes into `webhook_inbox` once, so a repeat is acknowledged and ignored. A
payment for an open request marks it paid and publishes `PaymentConfirmed` with the gateway's UPI
reference (UTR), in that transaction. The simulator signs the raw body with HMAC-SHA256 under the
webhook secret the admin entered, in `X-Simulator-Signature: sha256=<hex>`; its body is
`{"eventId", "orderId", "status": "paid", "amountPaise", "utr", "paidAt"}`.

**Billing makes a QR for a bill** (`upi_request`), for an amount up to what is due, idempotently.
A bill has at most one QR waiting: making another cancels the first, and while one waits the
desk takes no other payment and asks for no cancellation of the bill, so money can't arrive twice
for the same due. The desk can cancel it. When `PaymentConfirmed` arrives, billing records a
payment by the `upi-gateway` method with the UTR as its reference, received by whoever made the
QR, and its due falls. If the money can no longer be applied (the bill was cancelled, or what is
due is now less), the QR is marked `unmatched` and audited; nothing is recorded on the bill beyond
what is due.

**Unmatched money is listed until it is given back** (`unmatched_payment`, REQ-BILL-016). It keeps
the amount, the UTR, when it was paid and why the bill couldn't take it. Whoever approves refunds at
the bill's site sees what waits, oldest first, refunds it in the gateway's own dashboard, and
records the gateway's refund reference here. Recording it moves no money. It isn't a `refund`
(ADR-055): the money was never on the bill, so it has no receipt and no part in a day-end close.

**Gateway UPI isn't counted at the till.** It goes to the lab's bank account, so a day-end close
(ADR-056) expects only cash and hand-recorded UPI, and a gateway payment is recorded even after
the person who made the QR closed their day. The cash limit doesn't apply to it.

## Alternatives considered

- **The gateway's hosted payment page.** The patient would need a phone link and a browser; a QR on
  the desk's screen is what Indian patients already scan.
- **Polling the gateway for each QR's status.** Many calls per QR, and slower to show "paid"; the
  webhook is the gateway's own notice. The desk's screen polls our server instead.
- **Turning a surplus into an advance automatically.** It would hide a desk mistake behind a receipt
  the patient didn't ask for; the one-waiting-QR rule prevents surpluses, and an unmatched payment
  is refunded through the gateway.

## Consequences

- The webhook's URL is shown to the lab admin when they connect, to enter at the gateway.
- Writing a real provider's adapter needs that provider's API keys and sandbox, which the pilot
  supplies once it chooses (plan §14).
- Refunding a gateway payment through the gateway comes with the first real adapter; until then
  a refund of such a bill is cash or UPI by hand (ADR-055).
