# ADR-078: Phase 1's departments on the general template, laid out by department

- **Status:** Proposed
- **Date:** 2026-12-20
- **Changes:** implementation guide §10.2 (the general template is at version 10 and serves Phase 1's
  departments; departments' own templates come with their modules) and §22.17 (`report_settings`
  gains `departments`). Builds on ADR-075 and ADR-077

## Context

Guide §10.2 ships "a template for each report type (general, haematology, microbiology and so on)",
and the Phase 1 schedule lists "every department's template". What a department's report needs
differs in kind only where its results do:

- Haematology, clinical pathology, biochemistry, serology and immunoassay report parameters with
  values, units, flags and reference intervals, or a narrative answer. The general template already
  prints all of these, and earlier results, interims and amendments, for any test.
- Microbiology needs organisms and antibiotic sensitivity tables, and histopathology and cytology
  need gross and microscopic descriptions and synoptic reports. Their results don't exist until their
  modules do: microbiology is Phase 2 and histopathology Phase 3 (plan §8, §9.5, §9.6).

What labs ask of a multi-department report in Phase 1 is how its departments are laid out: many
print each department under its heading, and some put each department on its own page, so it can be
handed to the right desk or filed apart.

## Decision

- The general template serves Phase 1's departments. A department gets a template of its own when
  its results need one, with the module that makes them: microbiology's with the microbiology
  module, histopathology's and cytology's with theirs.
- The lab admin chooses, in the report settings, how reports lay out their tests: all together in
  the visit's order (the default, as before); by department, under each department's heading; or by
  department, each starting a page of its own.
- Departments come in the catalogue's fixed order: haematology, clinical pathology, biochemistry,
  microbiology, histopathology, cytopathology, then tests whose version names no department, under
  "Other tests". Tests keep the visit's order within a department.
- The layout is part of the settings' configuration hash, as it changes what a version prints. It
  is left out of the render model's JSON when tests print together, so existing reports hash and
  print as before.

## Consequences

- A lab can print reports by department without a second template to keep in step.
- The general template goes up to version 10.
- Guide §10.3 has the golden fixtures cover a long, multi-page report. A by-department baseline
  needs a person's approval (ADR-029), so the layout is tested by its text and model until one is.

## Alternatives considered

- **A copy of the general template per department.** Five templates printing the same rows, each to
  be versioned, golden-tested and kept in step, with nothing that differs.
- **A report per department.** It would split one visit's signing, delivery and dues across several
  reports, against the one-report-per-visit model of ADR-046.
