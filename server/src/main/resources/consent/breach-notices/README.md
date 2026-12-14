# Breach notice templates

The notices a lab sends after a personal data breach, as counsel approves them (ADR-034,
REQ-CONS-009): one for the affected patients, under DPDP Rule 7(1), and one for the Data
Protection Board, with its intimation under Rule 7(2)(a) and its report under Rule 7(2)(b). A
notice is made from the latest version of a template, an incident's latest assessment and the
details of the lab's published privacy notice. It is kept exactly as it was made when it is sent:
the patients' when the first patients are added, and each of the Board's when the lab records that
it was sent.

The server reads every `<template>/<version>.yaml` here at start-up, and refuses to start if one is
invalid. There are none until counsel approves the first, so until then no lab can tell patients or
the Board. Local runs use the demo text in `tools/dev/demo-breach-notices/`, which is never copied
here.

## A template

```yaml
template: patients           # patients or board
version: 1                   # 1, then 2, and so on
approval:
  approvedBy: The lawyer, and their firm
  approvedOn: 2027-01-20
  reference: The opinion or engagement letter the approval was given in
text:                        # each language, in the order they are offered; English always
  en: …
  hi: …                      # the Board's template has English only
```

Every text in a language is required. Placeholders are written `{name}`, and each text may use only
the ones listed for it below; the server refuses any other, and any stray brace.

### The patients' template

| Text | What it says | Placeholders |
|---|---|---|
| `title` | The notice's title | |
| `drill` | The first paragraph of a drill's notice | |
| `introduction` | Who is telling the patient, and why | `fiduciaryName` |
| `happened` | The heading of what happened | |
| `involved` | The line before the list of personal data | |
| `timing.between`, `on`, `since`, `before`, `unknown` | When it happened, for each case | `from`, `until` |
| `timing.aware` | When the lab became aware of it | `aware` |
| `consequences`, `measures`, `steps` | Each list's `heading`, and `none` for an empty one | |
| `contactHeading`, `contact` | Who to contact | `fiduciaryName`, `contactEmail`, `contactPhone` |
| `codes` | A text for every code of `kind`, `data`, `consequence`, `measure` and `step` | |

### The Board's template

| Text | What it says | Placeholders |
|---|---|---|
| `drill` | The first paragraph of a drill's notice | |
| `intimationTitle`, `intimationIntroduction` | The intimation's title and opening | `fiduciaryName`, `fiduciaryAddress` |
| `reportTitle`, `reportIntroduction` | The report's title and opening | the same, and `intimated` |
| `headings` | `nature`, `extent`, `timing`, `location`, `impact`, `facts`, `mitigation`, `findings`, `remedial`, `intimations`, `contact` | |
| `extent` | How many may be affected, before the list of personal data | `affected` |
| `timing` | As for patients | as for patients |
| `locationUnknown`, `findingsNone` | What the notice says when the assessment doesn't say | |
| `intimations.told`, `waiting`, `unreachable`, `held`, `none` | How the patients were told | `told`, `first`, `last`; `waiting`; `unreachable`; `held` |
| `contact` | The lab's contact | `fiduciaryName`, `contactEmail`, `contactPhone` |
| `codes` | A text for every code of `kind`, `data`, `consequence` and `measure` | |

The codes are those of the API contract: `BreachKind`, `BreachData`, `BreachConsequence`,
`BreachMeasure` and `BreachStep` in `contracts/openapi/consent/consent.yaml`. A new code needs a new
version of each template that gives a text for it.
