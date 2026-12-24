# ADR-134: HL7 analyzers that ask for their tests, and controls in older messages

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-125, implementation guide §11.5 and §22.14. Requirements REQ-INST-015 and REQ-INST-017

## Context

ADR-125 refused every HL7 query, because analyzers share no one query, and `hl7-v2-obr` marked no controls. So the bench
chose each sample's tests on the analyzer, and its controls arrived as results of unknown samples.

Two standards settle part of this. IHE's Laboratory Analytical Workflow (LAW) profile defines the query and the orders
that answer it ([PaLM TF-2b revision 11.0](https://ihe.net/uploadedFiles/Documents/PaLM/IHE_PaLM_TF_Vol2b.pdf), §3.27
and §3.28). HL7 v2.4 gave OBR-15 a seventh component, the
[specimen's role](https://www.hl7.eu/HL7v2x/v24/hl7v24typSPS.htm), where `Q` is a control
([table 0369](https://terminology.hl7.org/CodeSystem-v2-0369.html)).

## Decision

1. **A dialect of its own, `ihe-law`.** It reads the sample ID from SAC-3 and the control mark from SPM-11. An analyzer
   is given it only when its manual says it follows the profile. `hl7-v2-obr` and `hl7-v2-spm` still refuse queries.
2. **A query for one sample by its ID is answered** (`WOS` and `WOS_INFORMATIONAL_RACK`), from the order cache, so it
   works while the internet is down. Queries for all work, a rack position, a tray or an isolate are refused (AR).
3. **Orders go on a second connection,** as the profile requires. The analyzer connects to the agent to ask and to
   report, and the lab enters the port it takes orders on. The agent connects, sends the orders, waits 30 seconds for
   the answer and closes.
4. **Each test is an order with a new random ID.** An analyzer refuses an ID it has seen, so a query repeated because
   its answer was lost is answered again and brings no second order.
5. **Nothing about the patient is sent.** The profile makes those details optional.
6. **The specimen's type is sent as HL7's null** (SPM-4), because the agent doesn't know it. The profile asks for it on a
   patient's sample, so an analyzer that needs it refuses the order.
7. **The analyzer's answer is kept** like anything else it sends, with how many tests it refused as the problem.
8. **`hl7-v2-obr` marks a control by the role `Q` in OBR-15.7,** and by nothing else.
9. **An acknowledgement names the application the analyzer addressed,** and repeats its character set and profile.

## Consequences

- An analyzer that asks in its maker's own way (such as `QRY^Q02`) still has its tests chosen by the bench. Its query,
  or its own control mark, comes with a dialect made from its manual and a recording.
- An analyzer that marks its controls in another place still sends them as results of unknown samples. The lab finds out
  by running a control during interface validation, before the analyzer goes live.
- The analyzer's codes are sent as its own coding system, `99LAB`. A model that checks the name needs its own dialect.
- The recordings are synthetic, written from the profile. **No LAW analyzer has been tried.**

## Alternatives considered

- **Guessing makers' queries and control marks from memory or forums.** Rejected: a wrong order runs the wrong test, and a
  wrong mark puts a control on a patient or a patient in QC.
- **Sending orders back on the connection the query came on.** Rejected: the profile asks for two.
- **Working the specimen's type out from the tube.** Rejected: the tube says what was drawn, not whether the analyzer
  gets whole blood, plasma or serum.
