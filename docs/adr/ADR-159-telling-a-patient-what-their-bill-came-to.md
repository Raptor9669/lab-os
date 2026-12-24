# ADR-159: Telling a patient what their bill came to

- **Status:** Proposed. It sends nothing until counsel's notice names the two new purposes and each lab registers the message
- **Date:** 2026-12-23
- **Changes:** ADR-030 (purposes), ADR-040, guide §12.2 and §22.12, and the module table (`billing` may use `consent`).
  Requirement REQ-BILL-032

## Context

A bill or a receipt could only be printed. Patients ask for it on their phone, and competing products send it.

## Decision

1. **The desk sends it.** Nothing goes out on its own. It can be sent again, such as after a payment, and the bill shows when it last was.
2. **It is a short text:** the lab, the bill's number, its total, what was paid and what is due. It names no test, because
   anyone who picks up the phone can read it. It says that it isn't the bill, which the desk prints.
3. **It has consent of its own.** The purposes `bill-by-whatsapp` and `bill-by-sms` are separate from reports', since a patient may want
   one and not the other (ADR-030). WhatsApp is used when both are given. No approved notice has them yet; the demo notice does.
4. **Not for a client's bill.** What a company or hospital pays is between it and the lab.

## Consequences

- **For counsel:** add the two purposes to the first approved notice. **For each lab:** register the text on DLT and WhatsApp.
- What was sent isn't kept, because the message carries the patient's privacy link. The bill keeps its channel, time and sender.

## Alternatives considered

- **A link to the bill itself.** It names the tests, so it needs a page behind the same check as a report's link. It can follow if labs ask.
- **Using the consent given for reports.** Rejected: consent is for the purpose it was asked for (plan §4.2).
