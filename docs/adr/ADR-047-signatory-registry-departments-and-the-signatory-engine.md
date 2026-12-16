# ADR-047: The signatory registry, departments and the signatory engine

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §5.7 (the `signatories` block of a rule-pack), §22.3 (what
  `staff_profile` holds and the `StaffRegistry` API), §22.9 (a test version's department) and
  §22.17 (the signatory-engine basics and `reporting.report.authorise`). Builds on ADR-045
  (rule-packs and site details) and ADR-046 (reports before signing)

## Context

Iteration 1.4 (guide §20.1) includes the signatory-engine basics. Plan §4.3 and §11 allow only a
registered medical practitioner with a postgraduate qualification in pathology, microbiology or
biochemistry to sign, and only within their own subject. The Supreme Court (12 Dec 2017, North
Gujarat Unit … v. North Gujarat Pathologists Association) and the MCI Board of Governors' order
reported on 5 Apr 2019 say the same. Plan §4.3 keeps these rules configurable, because the 2020
Clinical Establishments amendment is being challenged in court. Neither source says which test
departments fall under which subject.

Signing needs three things the code doesn't have yet:

- a department on every test;
- a registry of each signatory's qualifications and council registration;
- the rule that links subjects to departments.

DSC signing, which also checks the certificate's name against the registry, comes next (part 3).

## Decision

**Departments.** `platform` owns the department vocabulary, because the catalogue, rule-packs and
reporting all use it. There are six departments: haematology, clinical pathology, biochemistry,
microbiology, histopathology and cytopathology.
- Serology, immunology and molecular testing are left out until a pathologist and legal advice
  settle who signs them.
- Every catalogue test version names one department (`catalog.test_version.department`).
- A draft without a department can't be approved (`CATALOG_TEST_DEPARTMENT_MISSING`). Versions
  approved before this change keep no department, and their next draft chooses one.

**The staff registry.** `platform.staff_profile` keeps, for each staff member:
- the name their council registers them under;
- their postgraduate qualifications, each a degree (MD or DNB) in a subject (pathology,
  microbiology or biochemistry), up to six;
- their council registration: the council, the number, and an optional date until which it is
  valid.

Only the lab admin (`platform.staff.manage`) records the profile. It is versioned with the account,
so a change is made against the version loaded. The change is audited with codes only: the
qualifications, whether a registration is held, and its validity date, never the name or the
number. `platform.StaffRegistry.profile(user)` gives other modules the profile.
- NCAHP numbers for technologists, and warnings before a registration expires, come with their
  features.
- DCP, Laboratory Medicine and PhD-with-MBBS qualifications wait for the same decision as the
  contested departments.

**Signatory rules are a rule-pack field.** A pack's `signatories.subjects` maps each subject to the
departments its postgraduates sign for.
- National `2027.2` adds the first mapping:
  - pathology signs haematology, clinical pathology, histopathology and cytopathology;
  - microbiology signs microbiology;
  - biochemistry signs biochemistry.
- Its sources are plan §4.3, the 2017 judgment and the 2019 order. Its comments say the mapping is
  to be confirmed with the pilot's pathologist and legal advice.
- The Delhi, Haryana and Uttar Pradesh packs gain a `2027.2` that extends national `2027.2` and
  changes nothing else.
- The reader refuses:
  - a block with no subject;
  - a subject with no departments;
  - an unknown subject or department;
  - a department named twice.
- A pack without the block inherits it from its base, and `2027.1` has none.
- The content hash adds the field only when it is set, so the hashes already recorded for `2027.1`
  don't change.

**The signatory engine.** `SignatoryEngine.check(report, profile, today)` is a pure, deterministic
function. It returns a block for each of these:
- the report isn't ready;
- the site lacks details its reports must print;
- there is no council registration, or it expired before today's date in IST;
- there is no postgraduate qualification;
- the site's pack has no signatory rules;
- a test has no department;
- a test's department is outside every subject of the signatory's qualifications.

A signatory is eligible when there are no blocks. The report's details carry the result as
`signing` only for those who hold the new `reporting.report.authorise` (signatory) at the report's
site. The staff web shows each block in words, and says when nothing is in the way.

**What waits for signing (part 3).** The engine will run again at the moment of signing, inside the
signing use case, with the presence rule recorded then and the DSC certificate's name checked
against the registered name. Until then `reporting.report.authorise` only shows whether one may
sign.

**A fix to ADR-046.** A report's missing details are now the snake_case codes `site_address` and
`registration_number`, as ADR-024 requires of every enum.

## Consequences

- Whether a pathologist may sign a test comes from data the lab admin records and from a rule-pack
  reviewed in a pull request. Changing it needs no code, and the old version stays on record.
- Every test the lab adds or changes from now on names its department. Tests approved earlier have
  none until their next version, and until then the engine blocks signing them with a clear reason.
- The mapping, the left-out departments and the left-out qualifications are open questions for the
  pilot's pathologist and legal advice before a site goes live. Each answer is a new pack version.
- A registration with no validity date never expires in the engine. Councils that renew on a
  fixed cycle should have the date recorded, and warnings before it lapses come later.
