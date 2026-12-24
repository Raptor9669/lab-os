# ADR-057: Referring doctors

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §22.7 (`identity` owns `practitioner`) and §22.11 (what a visit
  keeps of its referring doctor). Builds on ADR-018 (practitioner identity) and ADR-039 (visits)
- **Changed by:** ADR-148, under which a doctor's details can be corrected

## Context

Plan §3.1 has the desk record the referring doctor from the slip, for the report copy only. Plan
§3.5 has the report show them. Plan §4.3 and §11 allow the referring doctor only for report copies
and service analytics, with no commissions. ADR-018 anchors a practitioner on their HPR ID and
council registration, never on a name alone, in a practitioner index the `identity` module holds.

India registers doctors with state medical councils and the National Medical Commission, dentists
with state dental councils, and AYUSH and homoeopathy practitioners with state boards and their
national commissions. A prescription carries the registration number.

## Decision

**The practitioner index.** `identity` keeps the lab's practitioners. Each holds:

- the name, as on the slip, without a title such as "Dr": the desk may type one, and it is dropped;
- the qualification, if the desk notes it, such as "MBBS, MD";
- where they are registered: the kind of register (medical, dental, AYUSH or homoeopathy) and the
  state, as its ISO 3166-2:IN code, or national for the register a national commission keeps;
- the registration number, in capitals without spaces;
- their HPR ID, when known: 14 digits.

One registration is one practitioner: the same register, state and number can't be added twice,
nor the same HPR ID. The desk and the lab admin add practitioners and find them by name, in any
script, or by registration number. Names match as patients' do, by trigram similarity of their
Latin form.

**The visit.** The desk may name a referring practitioner when making a visit. The visit keeps their
ID, name and qualification as they were, as it keeps the patient's details. Correcting the
referring doctor of a visit comes with report amendments.

**The report.** A report shows "Referred by" with the name and qualification when the visit names a
practitioner, and nothing when the patient came on their own.

**No commissions.** Nothing records money owed to a practitioner, and no list ranks practitioners by
what their patients spent (plan §4.3).

**Audit.** `identity.practitioner.registered`. The visit's audit event names the practitioner.

## Consequences

- A doctor is told apart from another of the same name by their registration.
- The doctor's copy of a report, in October, has a practitioner to send it to.
- Clinic-OS orders, in Phase 3, link through the same HPR ID and registration (ADR-018).

## Alternatives considered

- **Free text for the referring doctor.** Rejected: ADR-018 never identifies a doctor by name alone.
- **A fixed list of council names.** Rejected: the kind of register and the state name every council
  without the product carrying their names, which change.
