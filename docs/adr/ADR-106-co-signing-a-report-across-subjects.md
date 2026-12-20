# ADR-106: Co-signing a report across signatories' subjects

- **Status:** Proposed. It decides who signs a report, so it needs the pilot pathologist's approval
  and legal advice before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-21
- **Changes:** ADR-047 (a report may need more than one signatory), ADR-048 and ADR-049 (a batch's
  signature may start or continue a co-signing), implementation guide §10.4 and §22.17
  (`co_signing`, `co_signature`). Requirement REQ-REPT-032

## Context

The signatory engine (ADR-047) lets a signatory sign only the departments within the subjects of
their qualifications, by the site's rule-pack. A visit has one report (ADR-046). So a visit with a
blood count and a glucose had a report no one could sign unless one person held both subjects:
the pathologist was blocked for the glucose, the biochemist for the blood count. Most visits are
like this.

Three ways out were weighed. Changing the rule-pack so a pathologist signs biochemistry would be a
legal decision made in code review. Splitting the visit into one report for each subject changes
what a report is, and ADR-076 already turned down partial reports as separate documents. The third
is what labs with section heads do on paper: each signs for their section, on the one report.

## Decision

**A report is signed by as many signatories as its departments need.** The signatory who starts
signs every department within their subjects and names up to two colleagues. Each colleague, in
the order named, takes the departments still left that are within theirs; one a report doesn't
need signs nothing of it. Every department must find a signatory, no department is signed for
twice, and nobody signs outside their subjects or without a valid council registration. The
rule-pack's mapping of subjects to departments is unchanged.

**One PDF, every signature.** The report is rendered once, when the first signatory signs, with
every signatory's block: name, qualifications, registration and the departments they sign for.
Each signature is a PAdES-B-LTA signature added to that same PDF, so the earlier ones stay valid
and anyone can verify each. A co-signatory's block prints no time, since the PDF can't change
after the first signature: the signature itself carries its time.

**Authorised by the last signature.** Until then the report stays ready (or a draft, for an
interim), isn't delivered, and shows who has signed and whom it waits for. Each of those finds it
in their queue under "For my co-signature" and signs through their own signing helper, with their
own certificate and their own evidence of presence. The version records who signed last as its
signer and every signatory on its co-signing; its verification page names them all.

**Signatures stand only for the report as signed.** A co-signing names the report's row version.
When a result changes it is discarded; when anything else the report prints has changed, the next
signature is refused. A signatory at the site may also cancel it with a reason, as when the
colleague named is away. Either way the report is signed afresh, from the first signature.

## Consequences

- A lab with a single pathologist still cannot sign biochemistry: it needs a second signatory, or
  a rule-pack that says a pathologist signs it. That is the rule-pack's question, not this one's.
- A report with flagged results is still signed on its own by its first signatory (plan §3.5); a
  co-signatory may sign several waiting reports together, as each was reviewed when it was started.
- The first signatory's block says "Signed", not "Authorised", with its time, because the report
  is authorised only later. Template `general` is at version 12.
- Open, for the pathologist and counsel: whether a co-signatory should review only their own
  departments' values or the whole report, and whether the report should print the time of each
  co-signature, which would need a visible signature field instead of a printed block.
- Open: a co-signing isn't cancelled when a signatory named in it is deactivated; a colleague
  cancels it. The demo lab has one signatory, so it shows the need for a co-signatory but not the
  second signature.
