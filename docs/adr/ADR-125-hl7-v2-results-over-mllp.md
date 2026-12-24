# ADR-125: HL7 v2 results over MLLP

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-043, implementation guide §11.5, §22.14. Requirement REQ-INST-015
- **Changed by:** ADR-134, which answers the queries of analyzers that follow IHE's LAW profile, and marks controls in `hl7-v2-obr`

## Context

Many analyzers send HL7 v2 instead of ASTM. The guide (§11.5) has MLLP framing in the agent and messages read
through HAPI in `libs/hl7`. No model has been chosen for the pilot yet.

## Decision

1. **`libs/hl7` reads ORU and OUL messages** with HAPI's own parser of segments, of any version, without holding
   the analyzer to the standard's validation. Each value keeps its exact text.
2. **Two dialects, as data.** `hl7-v2-obr` takes the sample ID from OBR-3, as versions before 2.5 do.
   `hl7-v2-spm` takes it from SPM-2 and knows a control by the role `Q` in SPM-11. A model that differs needs a
   dialect of its own, a recording and its golden output.
3. **A message is kept before it is acknowledged.** The answer is AA when it was read, AE when it couldn't be and
   AR when it isn't results, or as MSH-15 and MSH-16 ask.
4. **A message cut short is kept but not read.** MLLP has no checksum, so 13 may be the start of 13.1. It isn't
   acknowledged, so the analyzer sends it again.
5. **A message repeated on the same connection** because its answer was lost is answered again and kept once.
6. **Pictures and documents (ED, RP) aren't results.** They stay in the kept message.
7. **Queries are rejected (AR).** HL7 v2 has no one query that analyzers share, so telling an analyzer its tests
   comes with the first model whose manual defines it.

## Consequences

- An HL7 analyzer's tests are chosen on the analyzer, or by its own software, until its query is built.
- `hl7-v2-obr` marks no controls, so their QC is typed (ADR-123).
- The recordings are synthetic, written from the standard. **No real HL7 analyzer has been tried.**

## Alternatives considered

- **Parsing HL7 by hand.** Rejected: the plan (§8) chose HAPI, and escapes and repeats are easy to get wrong.
- **Reading what came of a message cut short,** as ASTM does. Rejected: ASTM's frames have checksums.
