# ADR-123: QC values read from analyzers' messages

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-083, implementation guide §22.14, §22.15. Requirements REQ-QUAL-013, REQ-QUAL-014

## Context

ADR-083 has staff type QC values. Analyzers already send them, and `instruments` keeps each with the outcome
*quality control*. The guide (§22.15) has `quality` listen to `QcResultReceived`.

## Decision

1. **Only a live analyzer's values count.** `instruments` announces `QcResultReceived` with the message's ID, and
   `quality` reads its control values. What an analyzer sent before its interface was validated isn't QC.
2. **The lab says what each control's sample ID is.** For each analyzer, a signatory or the quality manager sets
   which material a sample ID means. Opening a new lot moves the ID to the new material.
3. **A value is recorded only by what the lab approved:** its control ID, an approved mapping of its code, a
   material in use and in date, and a target, in the target's unit or with none given.
4. **Anything else waits, with what it needs.** Nothing is guessed or dropped. Once that is set up, staff record
   the waiting values, or dismiss one with a reason. A value is recorded once.
5. **A run's time is when the agent received it,** not the analyzer's clock, which may be wrong.
6. **Levels sent within 30 minutes count together.** Many analyzers send each level in its own message. The 2-2s
   and R-4s rules compare levels of one run, so they look at those too, and so does the passing run that resolves
   a violation. **A pathologist must approve the 30 minutes.** Runs typed by staff stay as entered.
7. **A run read from an analyzer names no recorder,** and the screens say it came from the analyzer.

## Consequences

- A rejected control closes the QC gate as it arrives, without anyone typing it.
- A waiting value has not been checked, so it neither closes nor opens the gate. The QC page shows it first.
- A dialect that doesn't mark controls (`hl7-v2-obr`, ADR-125) sends them as results of unknown samples, which
  wait in the unmatched queue. Their QC is still typed.

## Alternatives considered

- **Recognising controls by lot number or name in the message.** Rejected: each model writes them its own way.
- **Holding results until waiting values are recorded.** Rejected: ADR-083 leaves tests without targets unchecked.
