# ADR-109: The biomedical-waste register

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §21 (the register moves up from Phase 2), §22.1 and §22.19 (the
  new module `statutory`). Builds on ADR-064 (a sample's waste category at disposal). Requirements
  REQ-STAT-001 to REQ-STAT-003

## Context

Plan §4.4 has the software keep, under the Bio-Medical Waste Management Rules, 2016, a daily register
by waste category, bar-coded bags, and records of handover to the common treatment facility (CBWTF).
Plan §9.4 puts the `statutory` module in Phase 2. The duty doesn't wait for a phase: a pilot lab
makes waste from its first day, and would keep this register on paper beside Lab OS.

ADR-064 records the category each *sample* was disposed of under. Most of a lab's waste is not
samples: gloves, needles, swabs and used reagent packs. So the register can't be worked out from
disposals.

## Decision

**A new module, `statutory`, starts with the register.** It depends only on `platform`. The rest of
the module stays in Phase 2: the monthly record, Form IV, the accident report, PCPNDT and disease
notification.

**A bag is recorded as it is closed.** Staff scan its bar code and enter its category under Schedule
I (yellow, red, white or blue), its weight to the gram, and how the waste was treated at the site
(none, autoclaved, microwaved or chemically disinfected). A bar code names one bag of the lab. The
time and the person are the system's, never typed.

**Staff choose the category and the treatment.** Lab OS records them and judges neither: which waste
goes where, and what must be treated first, is the lab's own procedure under the Rules.

**A bag leaves in a handover.** Staff choose the bags waiting at a site and record the facility, the
vehicle, who took them, and the facility's receipt number when it gives one. A bag leaves once. A
handover is final.

**A wrong entry is struck out, as in a paper register.** The quality manager or the lab admin strikes
out a bag still at the site, with a reason. It stays on the register, crossed out and uncounted, and
its bar code can be recorded again. Nothing is changed in place or deleted.

**The register** shows a site's bags over up to 31 days: each day's count and weight by category, in
India's days, then every bag with its status, then every handover.

**Permissions**, each at the sites a person works at: phlebotomists, technologists, the quality
manager and the lab admin see the register and record bags and handovers; the quality manager and the
lab admin strike out. **No plan leaves it out**, being a duty in law (plan §5.2).

## Consequences

- The register is part of the tenant export (ADR-091), and is kept for the 5 years that
  `retention-schedule.yaml` gives it, which counsel has still to confirm.
- Disposing of samples (ADR-064) and closing a bag stay two records. Joining them would mean
  scanning a bag at each disposal; the lab can ask for it once it has used both.
- A handover recorded wrongly can't be undone. The lab keeps the facility's receipt, and writes to
  the facility as it would today.
- The Rules limit how long untreated waste is stored. Lab OS lists the longest waiting first and
  doesn't warn, until the limit and its exceptions are confirmed for the pilot's state.
- The lab's waste officer or adviser should check the register against what the state pollution
  control board asks for, before the paper one is dropped.

## Alternatives considered

- **Leaving it to Phase 2.** The pilot lab would keep a paper register for a year, and Form IV would
  start with a gap.
- **Putting it in `specimen`.** The waste isn't specimens, and Form IV would then have to read
  another module's tables.
- **Editing a wrong entry, with its history kept.** An inspector reads a strike-out at once, and it
  needs no second view of what the entry used to say.
