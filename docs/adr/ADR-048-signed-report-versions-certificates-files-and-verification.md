# ADR-048: Signed report versions, signatories' certificates, write-once files and verification

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §4 (the local S3 row), §10.4 (what the server does for each
  step), §10.6 (the verification reference), §22.3 (the file store and the retention period) and
  §22.17 (`report_version`, `signing_certificate`, `sign_batch`, the Authorised status and the
  verification page). Builds on ADR-029 (rendering), ADR-046 (reports before signing) and ADR-047
  (the signatory engine)
- **Changed by:** ADR-141, under which a signed report can be voided; ADR-150, which warns before a certificate ends

## Context

Iteration 1.4 ends with signed reports (guide §20.1). Plan §4.3 and §11 require each report to be
signed with the signatory's own electronic signature, and plan §6.6 sets the targets: one report
in under 5 s, and 100 in under 2 minutes. Guide §10.4 splits signing between the server, which
prepares each document and embeds the signature, and the Lab Connect signing helper, which signs on
the signatory's USB token over PKCS#11 so the private key never leaves it.

This part builds the server's half: the checks on a signatory's certificate, batches, the signed
versions, where their PDFs are kept, and the public verification page. The helper, pairing, the
staff web's Authorise button and the presence rule come next (part 4), and delivery after that.

India's PKI is the CCA's. Its documents say what a certificate for this use is:

- The *OID Hierarchy for India PKI* (v1.0, 17 Apr 2015) and the *X.509 Certificate Policy for India
  PKI* (v1.10, §1.2) name Class 3, `2.16.356.100.2.3`, as the highest assurance level for a person,
  and `2.16.356.100.10.1` as the document signer policy, for an organisation's systems.
- The *Interoperability Guidelines for DSC* (CCA-IOG v4.1, 16 Jun 2026) say a person's CN is their
  name as in the CA's records, that an end-entity signing certificate asserts digitalSignature and
  never keyCertSign or cRLSign, and that `certificatePolicies` is always present. Annexure IV asks
  applications to trust only the CCA root, installed after checking its thumbprint, to validate the
  path as RFC 5280 does with the CAs' CRLs, and to honour the policies through the whole path.
- The CCA's roots page lists "CCA India 2022" and "CCA India 2022 SPL", both valid to 2042, as the
  current roots.

## Decision

**Signing library.** EU DSS 6.5.1 (LGPL-2.1, allowed by guide §8.7) signs PAdES, with PDFBox. The
server calls `getDataToSign` with fixed parameters (the certificate and its chain, the signing time,
SHA-256), and later `signDocument` with the same document and parameters and the token's signature.
Before embedding, it checks that the signature is the certificate's signature of what was asked.

**Level.** Every signature is PAdES-B-LTA: an RFC 3161 timestamp from the licensed CA's
time-stamping service, every certificate's revocation data, and an archive timestamp. A report
must stay verifiable for its 10-year retention, beyond the certificate's two-year life. Signing
refuses, rather than producing a weaker signature, when revocation data or a timestamp is missing,
or a certificate is revoked or expired.

**Where trust comes from.** `labos.reporting.signing.pki` is either:

- `online`: the CCA's roots from a folder (installed after their thumbprints are checked against
  the CCA's site, never fetched by the server), the licensed CAs' certificates, each CA's CRLs and
  OCSP as their certificates name them, and the licensed CA's time-stamping service; or
- `local`: a root and a time-stamping authority made on first start in a local key file, for
  development and tests only. What it signs is trusted nowhere else.

Production has no default and doesn't start until it names one.

**Checking a certificate.** A signatory registers the certificate on their token; it is checked
then, and again for each batch. It must:

- be within its validity at that moment;
- be a person's signing certificate: no CA basic constraint, digitalSignature asserted, not the
  document-signer policy;
- carry the signatory's registered name (ADR-047) as its CN, compared as words, ignoring case,
  punctuation, word order and a leading "Dr", since councils and CAs order Indian names differently;
- chain to a trusted root by RFC 5280, with none of it revoked by its CA's CRL;
- hold an accepted policy through the whole path, Class 3 by default
  (`labos.reporting.signing.accepted-policies`).

A refusal names the one reason. One certificate is in use per signatory; a new one replaces it, and
the old one stays, since signed versions name it. Audit events carry the certificate's SHA-256
fingerprint, never its subject.

**Batches.** Preparing a batch, as the signatory:

- each report must be ready, at a site where they hold `reporting.report.authorise`, and one the
  signatory engine lets them sign today;
- a report with flagged values is signed only on its own, after review (plan §3.5);
- each is rendered once, with the signatory's block, the time authorised and the QR code, the
  signing time fixed to the second;
- the batch keeps each PDF, what the token signs, the report's row version and a SHA-256 of its
  content (RFC 8785 canonical JSON of the unsigned render model), and lapses after 10 minutes,
  when a scheduled task clears its PDFs.

The helper shows the signatory the number of reports and the start of the batch's checksum, a
SHA-256 over every report's data to sign.

Completing a batch takes the token's signatures with its certificate. Nothing is signed unless the
batch is open and the signatory's, the certificate is the one registered for it and still in use,
and every signature is that certificate's signature of its report. A report whose content or row
version changed since is left out and named, as the signatory didn't see it; the rest are signed.
Embedding runs eight at a time, since each waits on the time-stamping service. Each signed PDF is
stored, then, in one transaction, each version is recorded, the report becomes Authorised, the
action is audited and `ReportAuthorised` is published.

These are internal services for the helper to drive in part 4. No REST endpoint signs yet.

**Versions.** `reporting.report_version` keeps, for each signed version:

- its number and status (Authorised, later Superseded);
- the content hash, and the template's ID and version (the general template is now version 2);
- where its PDF is, the PDF's SHA-256 and size;
- who signed, with which certificate, when, and until when it is kept;
- the summary its verification page shows: the lab and site, the patient's initials, age and sex,
  the test names and the signatory's registered name.

A version is never changed but to be superseded. An authorised report no longer follows its
results; a later change waits for amendments.

**Files.** `platform` gains a write-once file store, `FileStore`. A file is stored under its lab and
kind of record, never replaced: the same bytes again change nothing, and other bytes are refused.
It is read back only for its own lab. The retention schedule's entries gain `keptFor`, an ISO 8601
period, and a signed report is kept for the `reports` entry's 10 years.

- Production will store files in S3 under Object Lock in compliance mode, encrypted with the
  tenant's key (guide §15.3), added with the AWS infrastructure.
- Development and tests use a local folder whose files are never overwritten, as the audit anchors
  do. Guide §4's local MinIO is dropped: MinIO no longer publishes container images.

**Verification.** A version's QR code leads to `<verification-url>/r/<reference>`. The reference is
the lab's ID and the version's ID as 43 base64url characters, instead of guide §10.6's bare version
ID, so the page can set the lab before it reads, as row-level security requires. The reference is
not secret, because the page shows only the summary, never the patient's name or results.

The page needs no sign-in and runs as no one. It is rate-limited by address, creates no session and
sets no cookie. It comes in English and Hindi. Its own script hashes a chosen PDF with SubtleCrypto
and compares it with the version's SHA-256; the page's content security policy allows no
connections, so the file can't be uploaded.

`platform` gains `PublicPageKind` for such pages, with a filter chain of their own that sets the
tenant from the reference. Views of the page are not audited, as no one is signed in to attribute
them to. Staff who see a report can open each signed version's PDF, checked against its hash as it
is read.

## Consequences

- A signed report can be checked by anyone, for as long as it is kept, without Lab OS: a PDF reader
  validates its signature, and the verification page confirms its hash.
- Before a site goes live, someone must install the CCA's current roots after checking their
  thumbprints, and configure the licensed CA's time-stamping service. A missing piece stops the
  server, and a CA that can't be reached stops signing; neither yields a weaker signature.
- The name rule is a judgement: a pathologist or counsel should confirm it, or decide on a stricter
  one, before a site goes live.
- The local file store can't hold a file until a date as Object Lock does. It is for development
  and tests only, and production can't start without naming a store.
- The presence rule (plan §11) is checked from part 4, with the evidence the helper's device gives.
