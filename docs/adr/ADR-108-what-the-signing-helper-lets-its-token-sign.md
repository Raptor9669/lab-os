# ADR-108: What the signing helper lets its token sign

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-049 (the helper now checks what it is sent) and implementation guide §10.4.
  Builds on ADR-048 (what a batch signs). Requirement REQ-REPT-010

## Context

A signatory's Class 3 token holds their personal key. It signs reports, and equally a tax return, a
contract, a sign-in challenge or a certificate request. The signing helper signed whatever bytes a
`sign.request` carried once the signatory typed the PIN. The checksum both screens show (ADR-049)
proves that the helper received what the server sent. It says nothing of what that is, so a server
taken over, or a fault in it, could have had the token sign anything.

## Decision

**The helper signs only what a PDF's signature signs.** Before it asks for the PIN, it checks every
item of the batch (`ReportSignatures`, shared in `libs/connect-protocol`). An item must be:

- the signed attributes of a CMS signature, as one set in DER, which has a single reading;
- exactly those a PAdES baseline signature has: the content type, which must be *data*, the
  SHA-256 digest of the PDF and the signing certificate, and at most the algorithms used besides,
  which must name SHA-256;
- naming one certificate, the one in the token that the batch is for.

**One wrong item declines the whole batch.** The helper answers `sign.declined` with the reason
`not_a_report`, never asks for the PIN, and signs nothing. The batch closes as declined and the
staff web says why.

**The rule doesn't depend on who sent the batch.** It is checked on the PC, by the program that
holds the PIN, so no change on the server can switch it off.

## Consequences

- The token can't be used through Lab OS for a sign-in, a certificate request, a raw document or a
  signature of another kind.
- **What is left:** the helper sees a PDF's digest, not the PDF. A server taken over could still
  have it sign the digest of a PDF that isn't the report on the signatory's screen. The version's
  record, the audit trail and the signed file kept would show it afterwards; the helper can't see it
  beforehand.
- A change to what DSS puts in the signed attributes, in an upgrade, is declined by helpers until
  they know it. `ReportSignatures` is tested against what DSS really prepares, so the build fails
  first, and the helper is released before the server.
- A helper from before this decision signs without checking, so labs update theirs. No lab is live.

## Alternatives considered

- **Sending each PDF to the helper to hash and show.** It would close what is left, at the price of
  putting every patient's report on the signatory's PC, and of the helper building the signature's
  attributes itself. Worth deciding again after the pilot, with the signatories' and counsel's view.
- **Running EU DSS in the helper.** The same price, and a large library to keep up to date on every
  signatory's PC.
- **Signing each request with a key of the server's.** The channel already proves who sends it
  (ADR-042). It wouldn't help against a server taken over.
