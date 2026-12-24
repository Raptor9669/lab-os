# ADR-110: Reference ranges by trimester

- **Status:** Proposed. It decides which range a pregnant patient's values are read against, so it
  needs a pathologist's approval before a lab goes live (implementation guide §23.3)
- **Date:** 2026-12-22
- **Changes:** ADR-037 (what a range is for), ADR-039 (what a visit records), ADR-103 (what makes
  values be read again), ADR-104 (which critical limits count); implementation guide §22.9, §22.11 and
  §22.16. Requirements REQ-CATL-012, REQ-ORDR-018 and REQ-RSLT-026

## Context

Plan §11 and guide §22.9 ask for reference ranges by pregnancy trimester. ADR-037 left them for
later, and ADR-039 has the desk record only whether the patient is pregnant. So a pregnant patient's
values were read against ordinary ranges: a haemoglobin or TSH normal for her trimester was flagged,
and one abnormal for it might not be.

## Decision

1. **A range may name a trimester**, first, second or third, if it is for women. It stands beside the
   ordinary ranges for the same ages, and is approved with the version like any other.
2. **The visit records completed weeks**, from 1 to 42, with the answer that the patient is pregnant.
   The weeks may be left out, since a patient may not know them.
3. **The trimester is the one on the day of collection**, in IST: the weeks at the visit and the days
   since. The first ends with 13 weeks and 6 days, the second with 27 weeks and 6 days, as the
   American College of Obstetricians and Gynecologists counts them. The test result keeps it with
   the sex and age it was read against.
4. **Where a parameter has ranges by trimester for the patient's age, only hers applies.** A pregnant
   patient whose weeks nobody recorded, or whose trimester has no range, gets *no range*, never an
   ordinary one that would read the pregnancy as if there were none. Critical limits still hold
   (ADR-104): the tightest of the parameter's ranges, trimesters' included. A patient who isn't
   pregnant is never held to a trimester's limits. A parameter with no range by trimester reads as
   it did before.
5. **The desk or the lab admin corrects the answer**, with a reason (`orders.visit.correct`). The
   correction is kept with what the visit said before. The visit's results are read again exactly as
   they are when a sex or birth date is corrected (ADR-103): open tests at once, a validated one
   when it is sent back, and a report isn't signed in between.

## Consequences

- The bench sees the trimester on the test, and a warning when the weeks aren't recorded.
- Completed weeks are up to 6 days short, so a sample taken days after the visit may be read by the
  earlier trimester for up to 6 days. For the usual sample, taken the same day, it makes no difference.
- The database refused a value held to critical limits alone, so no value could be saved for a patient
  no range applied to when the version had critical limits. The check is dropped, and what ADR-104
  decided now holds.
- The report prints the range used, and doesn't yet say it is a trimester's.
- Ranges by method, which guide §22.9 also names, aren't needed: a version has one method.
