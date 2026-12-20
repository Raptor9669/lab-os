# ADR-079: Restricted viewing of sensitive results

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §6.6 (the audit actions for views are `results.test-result.viewed`
  and `reporting.report.viewed`, in the `<module>.<entity>.<verb>` form ADR-011's `result.viewed`
  predates) and §8.4 (the permissions `results.result.view-sensitive` and
  `reporting.report.view-sensitive`). Builds on ADR-050, which withholds sensitive reports from
  automatic WhatsApp and SMS

## Context

Plan §3.5 gives sensitive tests (HIV, genetic, PCPNDT-flagged) "their own release policy: no
automatic WhatsApp or SMS, and restricted viewing", plan §4.4 puts the HIV Act's access controls in
Phase 1, and plan §6.5 audits "every view of a sensitive result". ADR-050 added the `sensitive` flag
on a test version, approved with it, and the withheld sends. Who may see the values, and the audit of
each view, were left.

## Decision

- **Who sees them.** A sensitive test's values are seen only by staff holding a new permission in each
  module that shows them: `results.result.view-sensitive` and `reporting.report.view-sensitive`. The
  standard roles give both to technologists and signatories, who enter, validate and sign them. The
  lab admin, who otherwise sees results and reports to run the lab, doesn't hold them.
- **What the others see.** A sensitive test stays on the worklist and its report in the queue, marked
  sensitive, with its progress: work isn't hidden, only its values. Opening the result is refused
  (403). The report's page says the results are withheld and leaves out their values, and its preview,
  signed PDFs and letterhead copies are refused. The desk still sends a sensitive report when the
  patient asks (ADR-050): sending a link shows nobody the values.
- **Every view is audited.** Each opening of a sensitive test's result writes
  `results.test-result.viewed`, and each opening of a sensitive report's results (its page with its
  values, preview, signed version or letterhead copy) writes `reporting.report.viewed`, naming what
  was seen and, for a version, which. A refused opening writes nothing: no values were seen, and the
  refusal is in the access log.
- **Not yet.** Field-level encryption of these values under per-tenant keys (plan §6.5, ADR-005)
  waits for KMS on AWS; the `hiv` and `pcpndt` flags will imply `sensitive` when they come (ADR-050);
  counselling before release (plan §4.4) is a Phase 2 workflow.
- **Critical calls.** The critical-calls board lists a sensitive test's alert, so the call is still
  made in time, but never its values: the board is open to everyone who sees results, the lab admin
  and support sessions among them. The staff member making the call opens the test to read the
  value, which checks the permission and is audited like any other opening.

## Consequences

- A lab's admin runs the lab without seeing HIV and other sensitive results.
- Audit events grow with each view of a sensitive result, which is what plan §6.5 asks.
- A lab that wants its admin to see them gives the admin a role that holds the permissions, such as
  signatory, or later an Enterprise custom role (plan §5.3): a decision of its own, recorded with the
  grant.

## Alternatives considered

- **Hiding sensitive tests altogether from those without the permission.** The lab admin would lose
  sight of work that is late or stuck, and turnaround reporting would have holes.
- **Auditing every view of every result.** Plan §6.5 asks it only of sensitive results; auditing all
  reads would bury those views among routine ones.
