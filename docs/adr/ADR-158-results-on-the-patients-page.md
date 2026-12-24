# ADR-158: Results on the patient's page

- **Status:** Proposed. Off for every lab. A pathologist approves the words and drawings before a lab turns it on
- **Date:** 2026-12-23
- **Changes:** ADR-050 (what a report's link shows), ADR-075 (earlier results), implementation guide §10.6. Requirement REQ-REPT-046

## Context

A report's link shows who it is for and gives the PDF. On a phone, an A4 page is hard to read. Competing products give patients an
easier page with bars and trends, often with text written by AI. Plan §4.5 has any feature that interprets results assessed as
a medical device first, and AI is out of scope.

## Decision

1. **The page shows what was signed.** It reads the model the version was signed from: each value, unit, range and mark, the test's
   comment and the signatory's. Nothing is read from today's results, so the page and the PDF can't disagree.
2. **It draws, and doesn't interpret.** A number with both limits is drawn on a bar whose range takes the middle half; one far
   outside stops at the edge. The words beside it are the report's own marks, such as *Below the lab's range*. The page says that
   it doesn't tell what a result means, and to ask a doctor. No score, no advice, no arrows.
3. **Over time** shows the earlier values the report itself prints (ADR-075), by date, with a plain line through them when each
   is a number of its own day. A lab that prints none shows none.
4. **Only numbers are drawn.** `<0.5`, an answer or a narrative is shown as text.
5. **Not for** a report with a sensitive test, the doctor's copy, or a report being corrected. Those keep the PDF alone.
6. **Off until the lab admin turns it on,** in the delivery settings. The PDF stays the report, and comes first on the page.
7. **It works without JavaScript,** like every patient page. The drawings are SVG and hidden from screen readers, because the words say the same.

## Consequences

- A version signed before Lab OS kept what it printed (ADR-077) has only its PDF.
- The Hindi words need a Hindi reader's review, as every patient text does.

## Alternatives considered

- **A second, prettier PDF.** It would be an unsigned copy that looks like a report.
- **Explaining each test in plain words.** Useful, but the text needs a source and a pathologist's approval for each test.
