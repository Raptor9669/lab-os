# ADR-007: Report signing with the DSC helper and eSign

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.2, §4.3, §6.4, §6.6, §7.3, §11, §14 Q5; implementation guide v1.0 §2 row 11, §10.1, §10.4, §10.5, §11.1, §12.6

## Context

Under the IT Act, each report is signed with the signer's own electronic signature. A pasted signature image does not count (plan §4.2). Only eligible signatories may sign, within their own specialty (plan §4.3). A pathologist may sign hundreds of reports a day (plan §11). Signatures must stay verifiable long term (plan §7.3).

## Decision

- Signatories sign with their own Class 3 DSC on a USB token, through the Lab Connect signing helper (PKCS#11, batch signing). Aadhaar eSign through a licensed provider is for low-volume signers (plan §4.2, §7.3).
- Signing is split: EU DSS on the server, the DSC token in the signing helper, and timestamps from an Indian CA (guide §2 row 11).
- The server prepares the document and embeds the signature. The private key never leaves the token (plan §7.3).
- Signed PDFs use PAdES-B-LTA (plan §7.3; guide §10.4).
- The signing helper is a tray app in the signed-in user's session, because a Windows service can't show windows and often can't reach USB tokens (guide §11.1).
- Aadhaar eSign is used only if a signatory needs it (guide §10.5).
- Signature images never go in templates (plan §11).

## Consequences

- One PIN covers a batch. The helper shows the number of reports, the signatory and a batch checksum. The PIN stays in its memory for the batch only (guide §2 row 11, §10.4).
- At pairing, the server checks the certificate chains to a licensed Indian CA, is valid and Class 3, and matches the signatory registry (guide §10.4).
- Before signing, the signatory engine checks department eligibility, council registration, the presence rule and completeness (guide §10.4; plan §11).
- Each signed PDF is hashed (SHA-256) and stored under Object Lock (guide §10.1, §10.4).
- A signatory can sign from any PC that has the helper and their token (plan §6.4).
- Proposed targets: one report in under 5 s, and 100 in under 2 minutes (plan §6.6).
- The helper must find the PKCS#11 library for each common Indian token type. CI uses SoftHSM2 with a test CA (guide §10.4).
- eSign batches follow the provider's limits (guide §10.5). Whether some signatories use eSign is still open (plan §14 Q5).
- Phase 0 chooses a licensed CA's time-stamping service, and an eSign provider only if needed (guide §12.6).
