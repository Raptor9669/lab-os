# Runbook: the downtime drill

Status: draft for the Phase 1 exit (plan §9.4), then every quarter (plan §12.4). It proves that the
lab keeps working for **a full shift without the internet**, that analyzer results are kept and
forwarded, and that the shift's work is back-entered cleanly (ADR-092, ADR-097).

Run it at the pilot lab, on a quiet shift the lab chooses, with the lab admin, the front desk, a
technician at the analyzers and someone from our team. Real patients are served throughout: the
drill is the lab working on paper.

## A week before

- **Downtime labels.** The lab admin opens **Downtime kit**, reserves a downtime block for the
  site, large enough for a shift's samples with room to spare (50 to 1,000 IDs), and prints its
  labels on the site's label printer. Check a few with the desk's scanner.
- **Paper forms.** Print enough copies of the downtime registration form from **Downtime kit**
  for the shift, and keep them at each counter with the labels and the paper bill book.
- **Who does what.** The desk knows how to fill in the form and stick a label on each tube and on
  the form; the technician knows the analyzers keep running and that Lab Connect keeps their
  results.
- **Lab Connect.** In the ops console, the lab's **Lab Connect devices** are online, and no
  "Buffer growing" alert is open for them (guide §16.2).
- **Tell the lab's doctors** that reports from the shift will come after it ends.

## The shift

1. **Cut the internet** at the lab's router, at the start of the shift. Note the time.
2. **The desk** registers each patient on a paper form: name, mobile, tests, the paper bill's
   number, a downtime label on each tube and on the form, and the times of collection and receipt.
   Cash and payments go on the paper bill as usual.
3. **The analyzers** run the tubes by their downtime labels. Lab Connect keeps their results in its
   buffer (guide §11.4), at least 72 hours of them.
4. **Urgent results** are read off the analyzer and phoned to the doctor as the lab's paper
   procedure says. Write down who was called, and when.
5. **Restore the internet** at the end of the shift. Note the time.

## After the shift

1. **Lab Connect forwards its buffer** by itself. In the ops console, its PCs show online again
   within minutes, and the "Buffer growing" alert, which opens while a PC is online with results
   older than 15 minutes still unsent, closes once the buffer is forwarded. Results for downtime
   sample IDs wait in **Unmatched results**, because no visit has those samples yet.
2. **Back-enter each paper form**, in the staff web:
   - register the visit, marked as back-entry, with when it really happened and the paper bill's
     number;
   - collect what was paid on paper against the visit's bill;
   - enter each tube with the sample ID on its downtime label, and its times of collection and
     receipt.
3. **Results attach.** As each sample is accepted at the bench, its results waiting in **Unmatched
   results** attach to it by themselves. **Unmatched results** should be empty once every form is
   back-entered. Results are then reviewed and reported as on any day.
4. **Review.** The lab admin opens **Back-entry review** and checks each back-entered visit against
   its paper form, then marks it reviewed.

## Passing

The drill passes when:

- every paper form is back-entered and reviewed, and none is left over;
- every analyzer result of the shift is attached to its sample, and **Unmatched results** holds
  nothing of the shift;
- no result was lost: the analyzers' own counts for the shift match what reached Lab OS;
- every urgent result was phoned and written down.

## Record

| | |
|---|---|
| Date, site, and who took part | |
| Internet cut, and restored (times) | |
| Patients, paper forms and samples in the shift | |
| Results forwarded by Lab Connect, and the analyzers' own counts | |
| Results left unmatched after back-entry | |
| Visits back-entered and reviewed | |
| Urgent results phoned | |
| Passed | yes / no |
| What went wrong, and what we changed | |

The lab admin and the quality manager sign it. The validation pack's go-live checklist asks for it
(ADR-095). Keep the paper forms as the lab keeps its other records.
