# ADR-118: The data for an evidence certificate

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §10.6, §22.3 and §22.17. Requirement REQ-REPT-036

## Context

Plan §4.2: store a SHA-256 hash of every issued report, "and produce the data for a §63 certificate on
request". Section 63(4) of the Bharatiya Sakshya Adhiniyam, 2023 lets an electronic record in as evidence
with a certificate in the form of the Act's Schedule: Part A by the party, Part B by an expert, each
giving the record's hash. We have kept the hash since the first signed report, but nothing brought the facts
together.

## Decision

1. **We give the data, never the certificate.** The page says so. Its words, who signs it and what device
   it names are for the lab, its lawyer and the expert.
2. **For one signed version:** the lab, site, visit and version; the file's name, size and template; the hash
   recorded at signing and the hash computed again from storage at that moment; the signatory and the certificate
   they signed with; and every audit event of the report.
3. **Each event is checked against its own hash** as it is read, and the daily anchor in write-once storage
   that covers them all is named. Walking the whole chain takes longer the longer a lab has worked, and the
   restore check does it.
4. **A mismatch is shown, not hidden.** Opening a signed PDF whose hash differs fails; here the difference is
   the finding.
5. **No result and no patient's name.** So the lab admin draws a sensitive report's evidence without
   seeing the report. The PDF goes with it from someone who may open it.
6. **The lab admin draws it**, under `reporting.report.draw-evidence`, and each drawing is audited.

## Consequences

- `platform.AuditHistory` lets a module read its own records' audit events. It had no way to before.
- Where the server runs, its make and its serial number aren't in the data: Lab OS doesn't know them, and
  they are settled with the hosting (plan §7).
- Counsel should read the page before a lab uses it in a case (plan §14).

## Alternatives considered

- **Filling in the Schedule's form.** Rejected: it would put statements in the lab's mouth that only the
  person signing can make.
- **A PDF.** Rejected for now: the page prints, and a file of ours could be taken for the certificate.
