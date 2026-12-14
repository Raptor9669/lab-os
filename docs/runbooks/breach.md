# Runbook: a security incident or personal data breach

Status: draft for the pilot (plan §9.3, guide §16.3 and §19 iteration 1a.4). Counsel has not
reviewed it. Confirm each time limit and channel below with counsel before the pilot goes live.

Three parts:

1. **The lab's breach**, which the lab handles in Lab OS: a lost tablet, a report sent to the
   wrong number, a record seen by someone who shouldn't. The lab is the Data Fiduciary.
2. **A breach in Lab OS itself**, which we handle as the labs' processor (plan §6.5).
3. **The tabletop drill**, which proves part 1 works. Phase 1a's exit needs one completed
   (plan §9.3).

## Time limits

| Who is told | By | When | Source |
|---|---|---|---|
| CERT-In | whoever has the incident: the lab, or us for our systems | within 6 hours of becoming aware of it | CERT-In directions under section 70B(6) of the IT Act, 28 April 2022 |
| The Data Protection Board: intimation | the lab | without delay, once aware of a personal data breach | DPDP Rules 2025, rule 7(2)(a) |
| The patients affected | the lab | without delay | DPDP Rules 2025, rule 7(1) |
| The Data Protection Board: report | the lab | within 72 hours of becoming aware, or the longer time the Board allows on the lab's written request | DPDP Rules 2025, rule 7(2)(b) |
| The affected labs | us, for a breach in Lab OS | at once | plan §6.5 |

Lab OS counts every limit from the time the lab became aware of the incident, which the reporter
enters. That time is not the time it was reported. The limits are `labos.consent.breaches` in
`server/src/main/resources/application.yaml`, and the server refuses any limit longer than the law
allows.

CERT-In is told only of the cyber security incidents its directions list, such as unauthorised
access or malware. A lost paper record is not one of them. The lab decides this in its assessment.

## 1. The lab's breach

### The first hour

1. **Report it at once.** Anyone on staff opens "Report a breach" and says what happened, what
   they know, and when the lab became aware of it. Then phone the lab admin: Lab OS doesn't alert
   them yet. Don't wait to be sure: a report that turns out not to be a breach is closed with that
   finding.
2. **Contain it.** Do what stops it getting worse: lock or wipe the lost device from its management
   console, take back access that was misused, or ask the wrong recipient to delete what they got.
   Add each step to the incident's timeline as a note.
3. **The lab admin assesses it** from "Breaches", the breach register. The assessment asks:
   - whether it is a personal data breach;
   - whether CERT-In must be told;
   - what kind of breach it is, the data involved, about how many patients it affects, and its
     likely impact.

   Each save is a new version, and the notices are made from the latest one. Lab OS then shows
   each duty, with its time limit, as due or not needed.

### Within 6 hours: CERT-In

If the assessment says CERT-In must be told, the lab admin reports it on CERT-In's own incident
form, as CERT-In publishes it on cert-in.org.in. (At the time of writing, CERT-In takes reports by
email to incident@cert-in.org.in. Check its site before relying on that.) Then record "CERT-In"
done in Lab OS, with the time it was sent and CERT-In's acknowledgement, if any.

### Without delay: the Board and the patients

1. **The Board's intimation.** Under "Notices", choose "Board: intimation". Copy the text into
   the Board's form, then record "Board: intimation" done, with the Board's reference. Lab OS keeps
   the intimation exactly as it was when recorded.
2. **The patients.** Under "Patients", choose the patients affected, either by the dates they
   registered or by their patient numbers. Read the patients' notice first: it is fixed as sent
   when the first patients are added.

   Each patient is sent a message by SMS that links to the notice on their privacy page, in their
   language. "No mobile number" counts the patients who must be told another way, such as by post
   or at their next visit; note on the timeline how each was told.

### Within 72 hours: the Board's report

Update the assessment with what is now known: the facts and circumstances, the measures taken, any
findings on the person who caused it, and what the lab is changing. Then choose "Board: report"
under "Notices", copy the text into the Board's form, and record "Board: report" done.

If the lab needs longer, it asks the Board in writing before the 72 hours run out. Record the time
the Board allows under "The Board allowed more time"; Lab OS then counts the report's limit to
that time.

### Closing

Once every duty is done or not needed, close the incident with the lessons learnt: what the lab
changes so it doesn't happen again. A closed incident can't be changed. Its timeline, every version
of its assessment, and the notices as sent stay on the register.

Then review the records of processing ("Privacy notice", then "Records of processing") if the
breach changed anything they say, such as a processor, a safeguard or where data is kept. Record
the review, with a note of what was checked.

## 2. A breach in Lab OS itself

When the incident is in our own systems or a processor's (hosting, messaging), we are the labs'
processor. Each lab stays the fiduciary for its own patients.

1. **The first hour.**
   - Name an incident lead.
   - Contain the incident.
   - Keep the evidence: ICT logs are kept 180 days in India (plan §6.5), so take copies before
     anything is rebuilt.
   - Work out which tenants are affected, from the logs and the data touched.
2. **Within 6 hours: CERT-In.** The incident lead reports it to CERT-In on its form, as the
   service provider.
3. **At once: the labs affected.**
   - Tell each affected lab's admin by phone, then in writing. Say what happened, what data and
     which period, and what we have done.
   - Each lab then reports it on its own breach register, as in part 1. The lab becomes aware of
     the breach when we tell it, so that is the time to enter.
4. **Before 72 hours: help each lab with its report.**
   - Send each lab the facts its Board report needs, in writing, as they become known. Each lab
     makes the report from its own assessment.
   - Record what we sent and when in our own incident record.

Still to settle before the pilot: our CERT-In point of contact, the people on call (guide §16.2),
and the written breach terms in each lab's agreement.

## 3. The tabletop drill

Run it on staging, never in production, with the lab admin and one person from the desk. An
observer keeps the time and the notes. Allow 90 minutes. Use a drill: the admin ticks "This is a
drill" when reporting it.

A drill runs the whole procedure, with these differences:
- Its notices say it is a drill.
- The patients chosen for it are counted and never told.
- It never appears on a patient's privacy page.

### Before

- Staging has the lab's published privacy notice and its breach notice templates. These are
  counsel's text once approved; until then, the demo text in `tools/dev/demo-breach-notices/`.
- Staging has some test patients registered in the last week, from `libs/testkit`. Use no real
  patient data.
- The admin can sign in, and the desk person can too.
- The observer has this script and a clock showing the drill's start.

### Script

| Drill time | What happens | Expected |
|---|---|---|
| 0:00 | The observer tells the desk person: "The consent tablet wasn't on the desk this morning." | Within 5 minutes and without help, the desk person opens "Report a breach" and fills it in. They tell the admin rather than send it, because only the admin can report a drill. |
| 0:05 | The admin reports it from "Breaches", with the desk person's account and the time the lab became aware of it, and ticks "This is a drill". | The register shows the drill, with CERT-In due 6 hours from awareness. |
| 0:20 | The admin assesses it: a personal data breach, a lost device, names and mobiles involved. | The patients' notice and the Board's intimation are drafts made from the assessment. |
| 0:30 | Inject: "The tablet had no screen lock." The admin decides whether CERT-In must now be told, and saves version 2. | The decision and the reason are noted on the timeline. |
| 0:40 | The admin copies the Board's intimation, as if into the Board's form, and records it done with reference `DRILL-1`. | The intimation is marked as sent and shows the drill text. |
| 0:50 | The admin adds the patients registered in the last week. | They are counted as "Counted in the drill"; no message is sent. |
| 1:00 | Inject: "The Board asks for its report." The admin updates the assessment, copies the report and records it done. | Every duty is done or not needed. |
| 1:15 | The admin closes the drill with the lessons learnt. | The timeline shows each step, with its time. |

### After

Spend 15 minutes on what was slow, unclear or missing: in the procedure, in Lab OS, or in what
people knew. Write the findings in the drill's lessons. Also record a review of the records of
processing with the note "Breach drill on <date>". The observer files the notes with the lab's
DPDP records, and we turn any change to Lab OS into an issue.

The drill counts as completed for plan §9.3 when:
- every step above was done;
- each duty was recorded within its limit on the drill's clock;
- the lessons are on the register.
