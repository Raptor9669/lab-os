# ADR-095: The validation pack

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §13.1 (the journeys' results count), §13.5 (what the release's
  validation report holds, and where it goes in Phase 1), §14.1 (the Check pipeline builds it),
  REQ-OPS-001 to REQ-OPS-003. Builds on ADR-029 (golden baselines), ADR-085 (LIS verification),
  ADR-092 (the downtime kit), ADR-093 (migrating earlier results) and ADR-094 (the parallel run)

## Context

Plan §9.4 ends Phase 1 when "the validation pack is approved by the pilot lab's quality manager and
pathologist", and plan §12.2 rule 4 asks that "each release generates a traceability matrix and test
evidence automatically, which serves as ISO 15189 change control and NABL audit evidence". ISO
15189:2022 §7.11 and NABL 112A ask a lab to validate its LIS before use and after each change.

Guide §13.5 lists what a release's validation report holds: the version and date, the changes with
their requirement IDs, the traceability matrix and the test results, the open defects with their
risk, the changes that affect results or reports and ship switched off, and a sign-off page for
each lab's quality manager.

Today `tools/validation-report` builds only the traceability matrix, from the tests that run in
`./gradlew check`. The end-to-end journeys name requirements too (`[REQ-…]` in their titles), but
their results reach no report. And nothing turns the matrix into a document a quality manager can
read, check and sign.

The pack has two halves. Lab OS can prove the first: what this release does, and that its tests
pass. Only the lab can do the second: that its own configuration is right, on its own analyzers,
with its own staff. Its records are in Lab OS already: test approvals, interface and mapping
approvals, QC rules, LIS verifications, parallel-run comparisons and the drills.

## Decision

**The journeys' results count.** A Playwright reporter writes each journey's `[REQ-…]` outcomes in
the format the JUnit listener writes, with the commit they ran on. `./gradlew check` still builds the
matrix from its own tests alone; the pack takes the journeys' results as well.

**One pack per release, built from the code.** `tools/validation-report` builds
`validation-pack.html`, one self-contained page with no scripts that prints on A4:

- **The release:** its version, its commit, and the date it was built. A pack built from
  uncommitted changes says, on every page, that it is a draft and not a release.
- **The changes,** as the requirements this release adds, changes or withdraws, against the
  registry of the previous release.
- **The evidence:** how many requirements each layer verifies, the traceability matrix, and each
  test by requirement.
- **What a person checks:** the requirements verified by a manual run or by inspection, with room
  for who checked, when, and the result.
- **Open defects** and **changes that ship switched off**, from `docs/validation/release.yaml`,
  which the release's author keeps. Each defect names its risk and the requirements it touches;
  each switched-off change names its entitlement, so a lab's quality manager knows what to review
  before switching it on (plan §12.4).
- **Sign-off:** the lab's quality manager.

**The go-live pack adds the lab's half.** Built for a go-live, the pack adds a checklist of the
lab's own verification, each item naming where Lab OS keeps its record: the test catalogue approved
by a signatory; each analyzer interface and mapping approved; QC rules reviewed; a LIS verification
passed (ADR-085); a parallel run of at least 4 weeks with every difference explained (ADR-094);
earlier results migrated and checked (ADR-093); the downtime and restore drills; report layouts
against their golden baselines (ADR-029); staff trained. The pathologist signs beside the quality
manager. Lab OS doesn't judge these: the people who sign do.

**A pack is never built from failing or missing evidence.** The tool refuses when the matrix has a
problem, when there are no journey results, or when the journeys ran on another commit.

**Where it goes in Phase 1.** CI builds the pack after the server's tests and the journeys, and
keeps it with the build. Phase 1 has one pilot lab, and its onboarding manager hands the pack over;
its quality manager and pathologist sign the printed pack. Publishing packs in the ops console and
the staff web, as guide §13.5 says, waits for Phase 2, when there are labs to publish to.

## Consequences

- The Phase 1 exit criterion becomes a document built from evidence, and a signature.
- A requirement covered only by a journey shows as verified in the pack, but not in the matrix of
  `./gradlew check`. A high-risk requirement still needs a test that `check` runs.
- `docs/validation/release.yaml` is written by hand, and so can be wrong. It is reviewed with the
  release like any other change.
- Signatures are on paper in Phase 1: the signed pack is the lab's record, kept with its quality
  documents.
