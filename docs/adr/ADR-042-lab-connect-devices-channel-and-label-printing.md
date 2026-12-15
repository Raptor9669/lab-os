# ADR-042: Lab Connect: devices, the channel, and printing a visit's labels

- **Status:** Proposed
- **Date:** 2026-12-15
- **Changes:** implementation guide §11.2 (the enrolment code names the lab; how the channel port
  receives the device's certificate), §11.3 (protocol version 1), §22.6 (what `connect` owns and
  offers in iteration 1.2: printers, print jobs and certificates), §22.13 (printing labels) and
  §10.7 (the built-in label templates). Builds on ADR-003 (Lab Connect at the edge) and ADR-041
  (samples)

## Context

Iteration 1.2 (guide §20.1) prints a visit's labels through Lab Connect. Guide §11 describes the
agent and its channel: an outbound WebSocket over mutual TLS to `connect.<domain>`, enrolment with
a one-time code, a 90-day certificate from our device CA whose key is in AWS KMS, heartbeats every
30 s, JSON messages delivered at least once, and label printers that take raw ZPL or TSPL on TCP
port 9100. Guide §22.6 has `connect` own devices, enrolment codes, each device's inbox and the
commands sent to devices. Labels are rendered in the cloud from each lab's template with
Thymeleaf's text mode (guide §10.7).

The Lab Connect spike of iteration 0.5 never ran. Three things it depends on are still open:
the AWS set-up (the KMS key and the mutual-TLS load balancer), the code-signing certificate for
installers, and which label printer the pilot uses, and so whether it speaks ZPL or TSPL.

## Decision

**Enrolment.** The lab admin makes a one-time code for a site in the staff web. The code is 12
characters in Crockford's base32, shown as three groups of four (60 random bits). It is valid for
30 minutes and used once, and only its SHA-256 hash is stored. The installer asks for the lab's
ID, the slug its staff sign in with, as well as the code: the lab's ID lets the server set the
tenant before its first query, so the code is looked up under row-level security like everything
else. The agent makes its key pair (EC P-256), sends a certificate request with the code to
`POST /connect/v1/enrolments` on the public endpoint, and gets back its device ID and certificate.
Enrolment attempts are rate-limited for each lab, and every refusal looks the same, so a guesser
learns nothing.

**Certificates.** Device certificates are issued by our device CA through a
`DeviceCertificateAuthority` port. Development and tests use a local CA whose key is in a file;
production uses AWS KMS, in an adapter added with the AWS infrastructure. Starting without a CA
named fails, as with the audit anchor store. A certificate is valid for 90 days. Its subject names
the device and its tenant, and the server records every certificate it issues. The agent renews
its certificate over the channel, with a new key pair, once less than 30 days are left; once a
device uses its newer certificate, the older one is refused.

**The channel.** The agent opens one WebSocket to `/connect/v1/channel`, served only on its own
port (`labos.connect.channel.port`); no other path is served there, and the channel path isn't
served on the main port. Where the client certificate comes from depends on where TLS ends:

- in production, the mutual-TLS load balancer checks it against the device CA and passes the leaf
  certificate in `X-Amzn-Mtls-Clientcert-Leaf`; the server reads that header only on the channel
  port, so it can't be forged through the public load balancer;
- in development and tests, the server ends TLS on that port itself, with a certificate from the
  local CA, and asks for the client's certificate.

Either way the server checks the certificate itself: signed by the device CA, within its dates,
recorded for the device, and the device not revoked. A device that is revoked is disconnected,
and its certificate is refused from then on.

**Protocol version 1.** Each message is JSON with an `id` (UUIDv7), `type`, `v`, `sentAt` and
`payload` (guide §11.3). The agent's `hello` lists the versions it speaks; the server's `welcome`
names the one chosen, the server's time and the heartbeat interval. The agent sends a `heartbeat`
every 30 s. The cloud sends `print` jobs and `certificate.issued`; the agent sends
`certificate.request`. Each side acknowledges the other's messages with `ack`, which carries the
outcome. Delivery is at least once: the cloud resends a print job until it is acknowledged, and
the agent keeps the IDs of jobs it has handled, so a resent job never prints twice. The cloud keeps
each device's inbox, so a message it receives twice is processed once. The message types live in
one Kotlin library, `libs/connect-protocol`, which the server and the agent share, and their JSON
Schemas in `contracts/lab-connect/v1/`; the library's tests check every message against its schema.

**Device status.** A device is online while its heartbeats keep coming, and offline once none has
come for 90 s. The server compares the agent's clock with its own at every `hello`, and the staff
web shows a device whose clock is more than 30 s out. Alerts for a device that stays offline come
with monitoring (guide §16).

**Printers.** A printer is configured in the cloud, on the device that reaches it: its name, its
language (ZPL or TSPL) and its network address. A reinstalled PC needs only to be enrolled again
(plan §13). Printers on a Windows print queue, and report printers, come with report printing in
October (guide §20.2).

**Print jobs.** A print job is queued in the transaction of the use case that prints, sent after
that transaction commits, and resent until the agent acknowledges it. A job not delivered within
10 minutes (`labos.connect.print-jobs.expire-after`) expires, so labels never come out of a
printer long after someone gave up on them. The staff web shows each job as waiting, printed,
failed with the printer's reason, or expired.

**Labels.** The desk prints a visit's labels, or reprints them, on a label printer of the visit's
site. Each print is one job with a label for each sample, and each sample's print is audited. A
label shows the patient's name and patient number, their sex and age, the sample ID as a Code 128
barcode and as text, the tube type, the tests and the visit number: at least two patient
identifiers (plan §3.3). The name is printed in capital Latin letters, transliterated when it was
entered in another script, because label printers' built-in fonts have no Devanagari. Labels come
from built-in templates, one for ZPL and one for TSPL, rendered with Thymeleaf's text mode, for
labels 50 mm by 25 mm at 203 dpi. Each lab's own templates and label sizes come with the rest of
the samples work in August.

**The agent.** `lab-connect/agent` is a Kotlin program with two commands: `enrol`, and `run`, which
keeps the channel open, reconnecting with backoff, and prints the jobs it receives on TCP port
9100. Its key and certificate are kept in a file only its own user can read (guide §11.2). The
Windows service, the Windows certificate store, signed installers and updates, the buffer, the
analyzers and the signing helper follow in their own iterations, once the code-signing
certificate is in hand.

**Permissions and plans.** The lab admin enrols and revokes devices and sets up printers. Everyone
who makes labels, works at the bench or administers the lab sees printers and print jobs. Labels
are printed with the permission that makes them. Devices are in every LIS plan
(`connect.devices`, plan version 7).

## Consequences

- Nothing on a lab's network listens for connections, and a lab can enrol a device on its own, in
  minutes.
- The production channel can't run until the KMS key and the mutual-TLS load balancer exist;
  development and tests run all of it with the local CA.
- The pilot's printer decides between the two templates, which both print the same label. A
  printer that speaks neither needs a template of its own.
- Labels show names only in Latin letters until a printer's own Unicode font is supported.
- A label's commands, and so the patient's name, number, sex and age, cross the lab's own network
  from the PC to the printer unencrypted: label printers take raw jobs on port 9100 without TLS.
  The PC and the printer belong on the same trusted network, which the onboarding checks. Semgrep's
  `unencrypted-socket` rule flags the agent's printer connection for this reason.
- Two patient identifiers on every label, and every print audited, meet plan §3.3 and give the
  label trail a quality review can follow.
