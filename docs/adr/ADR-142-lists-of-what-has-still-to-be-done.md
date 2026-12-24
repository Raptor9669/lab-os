# ADR-142: Lists of what has still to be done: reports to give, samples waiting, a day's visits

- **Status:** Proposed
- **Date:** 2026-12-23
- **Changes:** ADR-050, ADR-072, ADR-073, ADR-076 and ADR-082 (what happens to a report that reaches no one), ADR-141 (who is
  told that a report was voided), ADR-041 (samples listed by the step they wait for); implementation guide §10.6, §22.8, §22.11,
  §22.13 and §22.17. Requirements REQ-REPT-030 (restated), REQ-SPEC-021 and REQ-ORDR-023

## Context

A signed report that reached nobody left only an audit entry (`operations-audit.md`, O25): the patient had agreed to no
channel, had no number, the message failed, or a test was sensitive. An amended report was listed only when the earlier version
had gone by a link, so a patient who took it on paper, or a doctor whose message failed, was never told (O4). Nothing listed the
samples that never arrived, or a day's visits, though plan §3.7 asks for that review every day (O12).

## Decision

1. **Every signed version opens an entry for each person who is to have it**, as part of the signing: the patient, and each doctor
   who had an earlier version. The entry says why it hasn't gone and closes when a link is sent, a print comes out, or staff record
   that they gave it on paper or told the person, with whom and how. Entries that are open are the desk's list, "Reports to give".
2. **A first version has reached the patient once one link has.** One that replaces another has only when every number and address
   that is still theirs has it, because each of them holds the wrong one.
3. **A voided report opens an entry too**, for the patient it named and each doctor who had it, and only a recorded call closes it.
   The patient is always listed: the lab can't know that nobody took a copy on paper.
4. **A report goes on its own when what stopped it ends**: the bill is paid, the lab stops holding reports for dues, or the patient
   agrees to a channel. Only one signed in the last 30 days, since an old report arriving unasked would confuse.
5. **A withdrawn link reopens the entry**, since it went to the wrong place.
6. **Samples are listed by site and the step they wait for** (collection, receipt, acceptance), the longest waiting first, for 30
   days. One whose tests were all cancelled isn't listed.
7. **A site's visits are listed by day**, with how far their tests are.

## Consequences

- A lab that doesn't send reports on their own sees every signed report on the list until it is given. That is the point: the list
  is empty only when every patient has their report.
- A report printed from its PDF, and not on a report printer, doesn't close its entry; staff record it.
- An entry holds IDs, a reason and staff's note. It is deleted with its report when the retention period ends.
- Reports signed before this have no entry. No lab was live then.
