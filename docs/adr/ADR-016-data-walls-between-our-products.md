# ADR-016: Data walls between our products

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §4.2, §6.1 (principles 1 and 13, Phase 0 list), §10.1, §13, §14 Q4

## Context

Our company is the processor for every lab on Lab OS and every clinic on Clinic-OS, and the data fiduciary for the future patient super app (plan §4.2, §10.1). Owning all three makes the walls between them more important, not less (plan §10.1). Using processor data for the super app would breach every DPA we sign and give labs a reason not to trust us (plan §10.1).

## Decision

- Data we hold as a lab's or clinic's processor is never used for the super app's own purposes, including to pre-fill a patient's profile (plan §10.1, §4.2).
- Each product has its own cloud account, database and encryption keys (plan §10.1, §6.1 principle 13).
- No shared data warehouse joins one product's data with another's. Analytics across products use only consented or anonymised data (plan §10.1).
- Staff access is split. People working on the super app have no route into lab or clinic tenants. Our support reaches tenant data only through support sessions (plan §10.1).
- The super app sees lab and clinic data only with the patient's consent, exactly as a third-party app would (plan §1, §10.1).
- The design leaves room for the super app to move into its own subsidiary (plan §10.1).

## Consequences

- Data moves from a lab to the app only with a patient consent record, following the ABDM HIP → PHR pattern (plan §6.1 principle 1). See ADR-019.
- If the super app is in its own subsidiary and is named a Significant Data Fiduciary, those duties stay with it (plan §10.1).
- Whether to use a separate subsidiary is still open. The lawyer advises before launch (plan §10.1, §14 Q4).
- This is the mitigation for the risk that processor data leaks into the super app because one company owns both (plan §13).
- The data walls are one of the decisions to get right in Phase 0, because they are expensive to change later (plan §6.1).
