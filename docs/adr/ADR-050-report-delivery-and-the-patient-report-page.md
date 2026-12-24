# ADR-050: Report delivery by WhatsApp and SMS, and the patient report page

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §10.6 (the patient link's form, its check and the opening that
  follows it), §12.2 (which delivery statuses exist before provider webhooks), §22.5 (what
  `integration` publishes), §22.8 (the delivery purposes' codes and the patient's language),
  §22.9 (the `sensitive` flag on a test version) and §22.17 (`delivery`, `delivery_code`,
  `delivery_settings`, and the API). Builds on ADR-031 (patient pages and their links), ADR-032 (the
  privacy page), ADR-033 (the outbox and message templates) and ADR-048 (signed versions)
- **Changed by:** ADR-140, which withdraws links sent to a number taken off the record; ADR-141, under which a voided
  report's links stop opening; ADR-142, which lists the reports still to be given; ADR-151, which lets a lab set quiet
  hours

## Context

Iteration 1.4 ends with "WhatsApp delivery and the patient report page" (guide §20.1). The plan
sets the rules: "WhatsApp is the main channel. Send a secure link protected by a DOB/OTP check,
never a bare PDF, and record the patient's consent for the channel" (plan §11). Sensitive tests get
"no automatic WhatsApp or SMS" (plan §3.5). Guide §10.6 adds that links expire after a period each
lab sets, 30 days by default, and that five failed checks lock a link for an hour.

ADR-031 already gives patient pages their form: server-rendered, no sign-in, no cookie, a random
token in the path of which only the hash is kept, and rate limits. ADR-033 gives the outbox, which
sends each message after the transaction that queued it, through the lab's own templates.

## Decision

**A delivery is a link of its own.** Each delivery of a signed version makes a patient link
`<patient pages>/d/<token>` (ADR-031's 256-bit token, with only its hash kept, in place of guide
§10.6's `r.<domain>/<token>`, so every patient page shares one domain the labs whitelist on DLT).
The message carries the link and the privacy page's link (ADR-032), never the PDF. The link opens
until the end of the day, in IST, that is the lab's link period after it was sent: 30 days unless
the lab admin sets 1 to 90 days. A desk that sends again makes a new link; the old one keeps working
until it expires.

**The check.** A patient whose record has a date of birth enters it as day, month and year. One
registered by age alone asks for a six-digit code sent by the delivery's channel to the delivery's
number, which works for 10 minutes and for five tries (the platform's `OneTimeCode`, which consent's
mobile check also uses). A link sends at most five codes an hour. Five failed checks in a row lock
the link for an hour; a code's failures count towards it. The third lock since the link last
opened closes it for good (added 2026-12-20: an hour's lock alone left five guesses an hour for
the link's whole life), and the lab sends the report again. The desk can also withdraw a link it
sent, one that went to a wrong number, say: it opens nothing from then on. Every check, code, opening and download is
audited under `reporting.report-link`.

**The opening.** Patient pages set no cookie (ADR-031), so a passed check returns a 15-minute
opening: a 22-character random secret whose hash the delivery keeps. The page carries it in the
hidden field of its forms (download, change language), never in a URL. Reloading the page asks the
browser to resubmit; after 15 minutes, the patient checks again. The page shows the lab, the
patient's initials with age and sex, the tests, the signatory and the version, as the verification
page does, and the download returns the signed PDF with its SHA-256 checked, marked `no-store`.

**Automatic delivery.** When a report is authorised, `reporting` sends its link once, unless:

- the lab admin turned automatic delivery off (`reporting.delivery.configure`);
- a test on the report is `sensitive` (plan §3.5);
- the patient agreed to neither `report-by-whatsapp` nor `report-by-sms`;
- the record has no mobile number.

It prefers WhatsApp to SMS and the patient's own number to another. A withheld delivery is
audited with its reason. A unique index on the version's automatic delivery makes the listener
idempotent. The message goes in the language the patient last read the notice in, English or Hindi.

**From the desk.** Holders of `reporting.report.deliver` (the desk, signatories and the lab admin)
see a signed report's deliveries on the visit and on the report, and send the latest version by a
channel the patient agreed to, to any number on the record, in English or Hindi. Sending is
idempotent per request. The desk may send a sensitive test's report when the patient asks; the
page warns, and the send is audited with who sent it.

**Consent purposes.** `report-by-whatsapp` and `report-by-sms` are fixed purpose codes that a
lab's notice templates must use for delivery to find them (`ConsentPurposes`). The consent check
happens when the delivery is made, as guide §22.8 requires.

**Statuses.** `integration` now publishes `MessageSent` (the provider accepted it) and
`MessageFailed` (retries ran out), on its `events` interface. A delivery is Queued, Sent or Failed.
Delivered and Read wait for the providers' webhooks (§12.2), which come with the first real
provider.

**Sensitive tests.** A test version gains `sensitive`, set and approved with the version, as the
first part of plan §4.8's release policy. The `hiv` and `pcpndt` flags will imply it when they come.
The pathologist decides which tests are sensitive.

## Consequences

- A patient's report reaches them on the channel they agreed to, behind a check that needs
  something only they know or hold, and the lab sees where it went and whether it was opened.
- A lab's notice must name the two delivery purposes with these codes. The demo notice does;
  counsel adds them to the notice templates they approve (plan §4.2).
- Each lab registers both message templates (`reporting.report-ready` and `reporting.report-code`)
  with WhatsApp and on DLT before going live.
- No cookie means an opening is lost on reload; the patient checks again. This is the price of
  ADR-031's choice, and is no worse than a bank's session timeout.
- Amendments (from September) will deliver the new version to everyone who had the old one, using
  the same delivery records.
