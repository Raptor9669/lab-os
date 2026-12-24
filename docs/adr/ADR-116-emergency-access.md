# ADR-116: Emergency access to restricted results

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-079, whose restriction this opens; implementation guide §8.4 and §22.3.
  Requirement REQ-PLAT-028

## Context

Plan §6.5: "Emergency ("break-glass") access requires a reason and is reviewed afterwards." Guide §8.4
adds that it is time-limited, audited and queued for the lab admin to review. The only records
restricted today are the reports and results of sensitive tests (ADR-079), which the lab admin sees
listed without their values.

## Decision

1. **One record, one person, one hour.** Opening takes a written reason. The hour is fixed: another needs
   another reason.
2. **To see, never to take away.** It opens the page, the preview and the signed PDF on screen. Printing
   at the lab and letterhead copies stay refused.
3. **Each module says what is restricted.** The platform keeps the accesses and the review. `reporting`
   and `results` tell it whether a record is restricted for this person (`RestrictedRecords`), and ask it
   before refusing (`EmergencyAccess`).
4. **Someone else reviews it.** The lab admin is the one role that needs this access, so in a lab with one
   admin nobody could review it. The quality manager may review as well. The database also refuses a
   review by whoever opened the record.
5. **The list carries no clinical data.** It names the visit, the kind of record, who, when and why.

## Consequences

- A role that sees a record's page but not its values can be given `platform.emergency-access.open`.
- The front desk can't open sensitive results: it doesn't see reports at all.
- Not yet: telling the lab admin at once by message, and the alert of guide §16.2, which wait for the
  monitoring stack. Until then the review list is where they show.

## Alternatives considered

- **Granting the role for an hour.** Rejected: it would open every sensitive result, not one.
- **Review by the lab admin alone.** Rejected, for the reason in point 4.
