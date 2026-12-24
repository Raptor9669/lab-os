# ADR-111: Samples in transit, and stability limits

- **Status:** Proposed. The limits themselves are clinical content: each is approved by the
  pathologist with its test's version (implementation guide §23.3)
- **Date:** 2026-12-22
- **Changes:** ADR-041 (a sample's steps), ADR-063 (what `past-stability` rests on); implementation
  guide §22.9 and §22.13. Requirements REQ-CATL-013, REQ-SPEC-017 and REQ-SPEC-018

## Context

Plan §3.2 has a sample go from Collected to In transit to Received, and plan §3.3 says: "Stability and
transport limits (maximum time, and room temperature, 2–8 °C or frozen) are set for each test. At
receipt, Lab OS warns when a sample is outside them." So far a sample went straight from Collected to
Received, the catalogue had no limits, and the bench rejected a sample as past stability by judgement.

## Decision

1. **A test's version says how long its sample keeps**: whole hours from collection to receipt, from
   1 hour to a year, at room temperature, in the fridge (2–8 °C) and frozen, with a source. At least
   one temperature has hours. One left blank is a temperature the sample isn't sent at. The limits are
   optional; the pathologist approves them with the version.
2. **Sending is a step** between collection and receipt, recorded by those who collect
   (`specimen.sample.send`), with what the sample is kept at. It is recorded once, like every other
   step. A sample tested where it was collected is received without it.
3. **At receipt the sample is checked against each of its tests' limits.** It breaches one when more
   time passed than the hours at the temperature it was sent at, or when that temperature has none.
   When no temperature was recorded, the fewest hours of any hold.
4. **A breach warns; it doesn't refuse.** The bench sees each test and by how much, and rejects the
   sample as past stability or accepts it. The warning stays on the sample, and the audit event of the
   receipt has how many tests it was for. The warning is worked out from the recorded times and the version ordered,
   neither of which changes, so it isn't stored.

## Consequences

- A test without limits gives no warning. A lab that wants the check sets its limits first.
- A sample received without being sent is held to the fewest hours, which may warn about one that was
  kept in the fridge. Recording the sending gives the right answer.
- One temperature is recorded for the whole way. Cold-box readings, batch manifests and missing samples
  are for the logistics module (plan §7, Phase 2).
- A back-entered sample (ADR-092) has no sending step, and is checked like any other without one.
