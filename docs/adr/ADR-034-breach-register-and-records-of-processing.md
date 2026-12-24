# ADR-034: The breach register, breach notices and records of processing

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §22.8 (the breach register and `processing_record`). Builds on ADR-030, ADR-032 and ADR-033
- **Changed by:** ADR-150, which lists a request near its time limit

## Context

Iteration 1a.4 (guide §19) adds the breach register and incident workflow, notice templates for
patients and the Board, and records of processing generated from configuration. It is done when a
tabletop drill runs on staging; Release 1a's exit criteria include a completed drill (plan §9.3).

The lab is the data fiduciary for its patients' data (ADR-006). DPDP §8(6) and Rule 7 make it tell
each affected patient of a personal data breach, and the Board, without delay. The patient is told
the breach's nature, extent and timing, its likely consequences for them, what the lab has done,
what they can do, and whom to ask (Rule 7(1)). The Board is told its nature, extent, timing,
location and likely impact (Rule 7(2)(a)), and within 72 hours, or longer if the Board allows on a
written request, a detailed report: updated details, the facts and reasons, the mitigation, any
findings about the person who caused it, the remedial measures, and the patients told (Rule
7(2)(b)). Rule 7 applies from May 2027. CERT-In's Directions of April 2022 make every body
corporate, the lab too, report the incidents they list within 6 hours of noticing one. We report
our own incidents to CERT-In and tell the labs at once (plan §6.5); the ops console that will carry
those to labs comes in 1a.5.

## Decision

- **An incident** is a record of its own, `consent.breach_incident`, real or a drill. It notes what
  happened, where, when it happened if known, when the lab became aware of it, and who reported it.
  It describes the incident and never names a patient: the patients it affects are rows of IDs.
- **Who can do what.** Anyone on staff reports a suspected incident (`consent.breach.report`). The
  lab admin works the register (`consent.breach.manage`): assesses each incident, records what the
  lab told whom, tells patients, and closes it.
- **The assessment** says whether the incident is a personal data breach under DPDP, and whether
  CERT-In must hear of it, with the kind of incident, the data involved, about how many patients
  are affected, the likely consequences, what the lab has done, and what patients can do. Those are
  codes, so a notice can say them in each patient's language. The Board's report also needs the
  likely impact, the facts, the findings and the remedial measures, which the admin writes. Each
  assessment is a version; a revision sends the last one's version in If-Match.
- **Obligations and deadlines**, all counted from when the lab became aware:

  | Obligation | Due | Not required when assessed as |
  |---|---|---|
  | Report to CERT-In | within 6 hours | not reportable to CERT-In |
  | Tell the Board | without delay | not a personal data breach |
  | Tell each affected patient | without delay | not a personal data breach |
  | Report to the Board | within 72 hours, or the date the Board allowed | not a personal data breach |

  Each shows as due, overdue, done or not required. The admin records when it was done and the
  reference given. The incident's timeline shows these deadlines with every step taken, and notes
  the admin adds as they work.
- **Breach notice templates** are counsel's text, in `consent/breach-notices/`: one for patients
  (English and Hindi), one for the Board (English). Each has a text for every code. As with notice
  templates, none ships until counsel approves it; `./dev` uses demo text that says it isn't
  approved. A notice keeps the text it was made with: the Board's are stored when recorded as
  sent, and the patients' when they are told, so a later template changes neither.
- **Telling patients.** The admin chooses the affected patients: those registered in a period, or
  a list of patient numbers. More can be added later, and nobody is told twice. A background task
  sends each a message with a link to their privacy page, which shows the notice in their
  language. The message goes to the first number on their record, in the language they last
  consented in. A patient without a number is counted, for the lab to reach another way. The
  Board's report says how many were told, and when (Rule 7(2)(b)(vi)).
- **Drills.** An incident can be a drill, run by the lab admin. A drill takes every step, but
  sends nothing: no patient is messaged, and each notice it makes is headed as a drill. It stays in
  the register marked as one. `docs/runbooks/breach.md` is the procedure and the tabletop drill's script.
- **Closing.** An incident closes, with what the lab learned, once each obligation is done or not
  required. A closed incident never changes.
- **Records of processing** are generated from configuration:
  - the lab's details and purposes from its published notice;
  - the retention schedule;
  - the rights-request periods;
  - `consent/processing.yaml`: whose data is processed, the processors, the safeguards and where
    the data is kept. It is unconfirmed until counsel and the lab confirm it.

  The admin reviews the record and records each review, which keeps a copy that never changes
  (`consent.processing_record`).
- **Events:** `BreachRecorded`, when an incident is reported, with IDs and codes only.

## Consequences

- **Staff aren't alerted yet.** The admin sees open incidents in the register; telling admins by
  message waits for staff notifications. The runbook says to phone the admin at once.
- **The Board and CERT-In are told outside Lab OS**, through the Board's digital office and
  CERT-In's reporting channels. The register keeps what was sent, when and the reference.
- **Counsel approves** the breach notice templates and the processing description. The new
  message is registered on DLT, and the Hindi text reviewed.
- **Our own incidents** will reach each lab's register through the ops console, in an iteration
  after 1a.5 (ADR-035). Until then we tell each lab by phone and email, as plan §6.5 says.

**If accepted:** update guide §22.8.
