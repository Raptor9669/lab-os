# ADR-044: Results: values as revisions, the range used, flags, and technical validation

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §22.1 (`results` and `specimen` may use `identity`'s `Sex`, which
  a visit's copy of the patient carries), §22.13 (`specimen` offers its samples to the modules that
  test them) and §22.16 (what `results` owns and offers in iteration 1.3). Builds on ADR-037 (tests
  and their versions), ADR-039 (visits), ADR-041 (samples) and ADR-043 (analyzer results)
- **Changed by:** ADR-127, which takes a value sent without a unit only where its mapping says so; ADR-144, under
  which a value can be not measurable, or withdrawn; ADR-147, which reads the worklist by department

## Context

Iteration 1.3 (guide §20.1) gives `results` ranges, flags and technical validation, for one CBC from
one analyzer. Plan §3.4 has each result store the catalogue versions it used, so an old report
shows what was true when it was issued; plan §3.5 has a technologist validate technically before a
signatory authorises, with normal results signed in batches and flagged results reviewed one by
one. Guide §22.16 requires that no value is ever overwritten and that validation is blocked while
the QC gate is closed. Calculations, delta checks, critical values, reruns and dilutions come in
September, and the QC gate with `quality` in October (guide §20.2).

A test's version holds its parameters, each with its unit (the base test's UCUM unit), the
decimals it is reported to, and reference ranges by sex and age band in days, of which at most one
applies to any patient (REQ-CATL-005); an approved version never changes.

## Decision

**Test results.** When a sample is accepted (ADR-041), `results` makes a *test result* for each
order item the sample carries, pointing at the version of the test ordered, with a *result* for
each parameter that version measures. It records, as the inputs of the range used, the patient's
sex as the visit recorded it (ADR-039) and their age in whole days on the IST day the sample was
collected. It reads the sample from `specimen`'s new `Specimens`, the visit from `orders` and the
version from the catalogue; it copies no name or number of the patient, and its screens read them
from the visit. An analyzer's result can be handled before the acceptance is, since each listener
runs on its own; both make a sample's test results the same way, and only once.

**Values are revisions.** A value is never overwritten. Each is a new revision of its result, with
its source: an analyzer, with the result `instruments` kept with its exact text (ADR-043), or a
technologist's entry. A revision that replaces a value carries a reason: the technologist's, or
"The analyzer sent it again" for a repeat. The latest revision is the result's value.

**The reported value, the range used and the flag.** For a parameter with a unit:

- a value that is a plain decimal number is reported rounded half up to the parameter's decimals;
- the range used is the version's range for the patient's sex, where a range for any sex counts
  and a patient recorded as other gets only those, whose age band holds the patient's age;
- the reported value is flagged *low* below the range's low limit, *high* above its high limit, and
  *normal* within them, limits included, so the printed value and its flag never disagree;
- a value with no range for the patient is flagged *no range*; one that isn't a plain number, such
  as `<0.1` or `***`, *not numeric*; and an analyzer's value whose unit isn't the parameter's,
  *unit mismatch*, which is never compared, since converting units is clinical content.

A parameter without a unit, such as a blood group, is reported as its text with no flag. Every
revision keeps the range it was flagged against and the analyzer's own unit and flags.

**Technical validation.** A technologist or signatory validates a test result, naming the version
of it they saw, once every parameter has a value and none has a unit mismatch; a value entered by
hand, in the parameter's unit, is how a mismatch is resolved. Up to 100 test results can be
validated together, all or none, when every value is flagged normal and the analyzer flagged none
of them; any other needs validating on its own, after its values are looked at. A validated test
result doesn't change in this iteration: a later analyzer value for it stays in `instruments`,
and reruns (September) decide what becomes of it. Validating one already validated changes
nothing.

**What waits.** The QC gate blocks validation once `quality` exists (October); until then, nothing
but the rules above does. Calculations, delta checks, critical values with their call log, reruns,
dilutions and reflex tests come in September; units shown in Indian conventions, such as lakhs per
cumm, come with reporting.

**The unmatched queue.** In `instruments`, a technologist or signatory resolves a result waiting in
the unmatched queue (ADR-043) by naming the sample it belongs to, which matches it again exactly as
the import would, or by dismissing it with a reason. It is never deleted, its exact text never
changes, and the audit log records who resolved it.

**Entitlements.** Each LIS plan's new version includes `results.results`.

## Consequences

- Every value can be traced to its source, the range it was flagged against and the version of the
  test it was recorded under, and every value it replaced is kept.
- A wrong unit can't be validated by accident, at the cost of entering the value by hand until the
  dialect or mapping is fixed; the pilot's analyzer decides whether mappings should name its units.
- Rounding before flagging means a value just outside a limit by less than the reported precision is
  flagged as within it; the pilot's pathologist reviews this rule, with the rest of the slice.
- `results` reads the patient's sex and age through the visit, so it depends on `identity` only for
  the type that names the sex, and keeps no copy of who the patient is.
- Until the QC gate exists, a validated result may come from a run whose QC failed; the slice is
  shown to the pilot, not used for patients, before October.
