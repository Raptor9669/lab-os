# ADR-066: Send-outs to reference labs

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.11 (what `orders` owns: `reference_lab` beside `send_out`;
  the item statuses Sent out and Result received are reached through it) and §10.2 (the general
  report template's version 3). Builds on ADR-039, ADR-048, ADR-058 and ADR-065
- **Changed by:** ADR-143, under which a test comes back undone and may be sent out again

## Context

Plan §3.1 lists "send-out tracking, the reference lab's report attached, and disclosure on our
report", and plan §3.5 has each report carry "the name of any referral lab that did a test" (ISO
15189:2022 §7.4). Guide §22.11 has `orders` own `send_out` (reference lab, dispatch, result
received) and the item side path Sent out → Result received. Guide §20.2 has August build
send-outs. A lab usually pours the test's sample into an aliquot first (ADR-065).

## Decision

**Reference labs.** The lab admin keeps the lab's reference labs: a name unique among those in
use (up to 80 characters), and optionally its city and its NABL certificate number (up to 60 and
40). A reference lab no longer used is retired, and its name may be used again; its send-outs
keep it.

**Sending out.** The bench sends out tests whose sample the lab has accepted: one dispatch to one
reference lab for one or more of a visit's tests, with an optional note of up to 200 characters,
such as the courier and docket number. Each test gets its send-out and moves from In process to
Sent out, once: a test sent out stays with that reference lab. The bench finds the tests by
scanning the tube, the aliquot it poured for them.

**Result received.** When the reference lab's report comes back, the bench records it on each
send-out: the report as a PDF, JPEG or PNG of up to 10 MB, its type read from its bytes, kept in
write-once storage as long as our own report (the retention schedule's `reports` entry, ADR-058's
store), and optionally the reference lab's report number. The test moves to Result received.
Recording the same file again changes nothing; another file once received is refused, since the
first stays as received. Staff who send out open the report; each opening is audited. The bench
then enters the reference lab's values as manual results and validates them as any others
(ADR-044).

**Disclosure.** The visit's tests carry the reference lab's name once sent out, and our report
says "Tested at" that lab under the test, with its city. The general template goes to version 3;
reports already signed keep the version they were rendered with.

**Permissions and audit.** Sending out and recording results is a bench task:
`orders.send-out.manage` goes to the technologist, the signatory and the lab admin, who also see
the reference labs. `orders.reference-lab.manage` goes to the lab admin. Each step is audited:
`orders.reference-lab.added`, `orders.reference-lab.retired`, `orders.send-out.dispatched`,
`orders.send-out.received` and `orders.send-out.report-viewed`. Sending out and adding a
reference lab are idempotent on their key.

## Consequences

- The send-outs list shows the bench what is still out, the oldest dispatch first, and what came
  back.
- A reference lab's values reach the report only through results' validation, so they are
  checked like our own.
- Tracking a reference lab's turnaround time, and electronic results from it, come later.
