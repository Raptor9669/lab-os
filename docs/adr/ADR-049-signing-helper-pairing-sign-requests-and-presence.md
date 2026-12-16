# ADR-049: The signing helper, pairing, sign requests over the channel, and the presence rule

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §10.4 (pairing, the PIN prompt and the token library), §11.1
  (the helper's window), §22.6 (`signing_helper`, `pairing`, the signing messages) and §22.17
  (who a batch is sent to, the batch's declined and failed states, and the presence evidence on a
  version). Builds on ADR-042 (devices and the channel), ADR-043 (messages for a device), ADR-045
  (rule-packs) and ADR-048 (signed versions and batches)

## Context

ADR-048 built the server's half of signing: certificate checks, batches, signed versions and
verification. Guide §10.4 gives the other half to the Lab Connect signing helper: a program in the
signatory's session that signs on their USB token over PKCS#11, so the key never leaves it. This
part builds the helper, pairs it with a signatory, carries batches to it over the channel, and adds
the Authorise button to the staff web.

Plan §11 also asks for evidence of presence: "Record evidence of presence (an on-site network or
device), with the exact rule set per state rule-pack", and plan §4.3 rules out remote sign-off
without being present or supervising.

## Decision

**The helper is a device of its own kind.** A `signing_helper` device belongs to one signatory (a
user ID) and to no site. It uses the channel, certificates and renewal the agent uses (ADR-042), now
in `lab-connect/common`, which both programs share. It may send only `signing.certificate`,
`sign.response` and `sign.declined`, and receive only `sign.request`; the agent may send none of
them. A device that sends a message its kind doesn't send gets a failed acknowledgement, and one
that sends what only the cloud sends is disconnected.

**Pairing.** Guide §10.4 has the signatory enter a code the helper shows:

1. The helper makes its key pair on the PC and posts `{lab, csr}` to `/connect/v1/pairings`. It
   gets a pairing ID and a 12-character code that lasts 10 minutes.
2. The signatory, signed in to the staff web with `connect.signing-helper.pair`, enters the code
   and a name for the PC (`POST /api/v1/connect/signing-helpers`). The server issues the helper's
   device certificate for that signatory.
3. The helper polls `/connect/v1/pairings/{lab}/{id}` every 3 seconds until it is paired, and keeps
   its certificate where only the PC's user can read it.

A wrong, used or expired code, or a lab that isn't active, is refused the same way. Starting is
rate-limited by lab and address, and polling by pairing. A signatory sees and revokes their own
helpers; the lab admin sees and revokes everyone's, from Lab Connect. Deactivating an account
revokes its helpers, as a system act: `device_revocation.revoked_by` may be empty only for a
signing helper.

**Registering the token's certificate.** When the channel welcomes the helper, it offers the chain
on the token (`signing.certificate`), and again whenever the token changes. The server registers it
as the signatory's by ADR-048's checks.

**A batch goes to the signatory's connected helper.** Authorising (`POST
/api/v1/reporting/sign-batches`) prepares the batch as ADR-048 says, and is refused with
`REPORTING_SIGNING_HELPER_NOT_CONNECTED` when none of the signatory's helpers is connected. The
`sign.request` is queued for that helper inside the batch's transaction (ADR-043), and resent until
the helper acknowledges it. The batch records the helper, and only that helper's answer is taken.

**The checksum.** Lab OS and the helper both show the batch's checksum: the SHA-256 of the
concatenated SHA-256s of what each report signs, in order, its first 8 bytes as four groups of hex
(`3F9A-07C2-B1D4-E865`). The signatory enters the PIN only when the two match.

**The helper.**

- A tray icon and a small window, in Swing and AWT from the JDK, rather than Compose for Desktop
  (guide §11.1): the window shows the number of reports, the signatory, the checksum and when the
  batch lapses, and asks for the PIN. It needs no library beyond the JDK, so the helper adds no
  dependency to review (ADR-027).
- The token is reached through the JDK's SunPKCS11 provider rather than DSS's
  `Pkcs11SignatureToken` (guide §10.4): the helper signs what the server prepared with
  SHA256withRSA or SHA256withECDSA, and the server checks every signature before embedding it, so
  the helper needs no DSS.
- The token's PKCS#11 library is set once with `lab-connect-signer token --library <path>`. The
  libraries of ePass2003, ProxKey, mToken and HYP2003, and where their installers put them, are a
  real-world input still to collect; once they are, the helper looks for them as guide §10.4 says.
  SoftHSM2 stands in for a token in CI.
- The PIN is typed for each batch, kept in a char array for that batch only and wiped after it; it
  is never written or sent. A refused PIN is asked for again, unless the token says it is locked.
- An answer the cloud hasn't acknowledged is sent again when the helper connects again; the server
  handles it once.

**When a batch isn't signed.** `sign_batch` gains two final states beside `completed` and `lapsed`,
each with a reason:

- `declined`, when the helper says so: the signatory declined, there is no token, the token holds
  no registered certificate, the PIN was refused, the token failed, or the batch lapsed;
- `failed`, when Lab OS refuses the signatures, with the problem's code (an invalid signature, a
  changed certificate or an invalid batch).

The staff web polls the batch every 2 seconds while it is open, and says why it closed.

**The presence rule.** A rule-pack says `signatories.presence`:

- `on_site`: a batch is made only with evidence that the signatory is at each report's site, and
  is refused with `REPORTING_PRESENCE_NOT_SHOWN` otherwise. A report whose site's rule became
  `on_site` after its batch was made, without that evidence, isn't signed.
- `recorded`: a batch is made either way, and the evidence is kept when there is some.

The evidence is that an agent of that site is connected from the same network address as the
signatory's helper: the address the connection came from, as the server or the TLS proxy saw it.
Each item, and the version signed from it, records the rule, the agent and the address. Rule-packs
2027.3 (national, and so Delhi, Haryana and Uttar Pradesh) set `on_site`.

**The address the connection came from.** With `server.forward-headers-strategy: framework`,
Spring's filter replaces the request's address with the leftmost `X-Forwarded-For` entry, which a
client can set to anything. The channel's handshake reads the request as it arrived instead: with
TLS at the server, the socket's address; behind the TLS proxy, the last entry, the one the proxy
appended.

## Consequences

- A signatory signs on their own token, with their PIN, after checking the checksum, and the server
  knows which helper signed each version and whether it was at the site.
- "Same network address" means the same public address. A helper on the lab's VPN counts as on
  site, and two places behind one carrier-grade NAT would look like one. Whether supervising from
  elsewhere may count, and what else may evidence presence, is to confirm with the pilot's
  pathologist and legal advice before a site goes live, as the 2027.3 packs note.
- Until the token libraries are collected, each helper's library is set by hand when it is
  installed.
- Other uses of the request's address (the patient pages' rate limit, and the enrolment and pairing
  rate limits) still take the leftmost `X-Forwarded-For` entry. Reading the proxy's entry for the
  whole server, for example with Tomcat's RemoteIpValve and the proxy's address as trusted, is a
  separate decision.
- The helper's Swing window looks plainer than a Compose one, and has to be checked by hand on
  Windows, where most signatories sign.
