# The India base catalogue

Common Indian tests, each mapped once to LOINC, UCUM and SNOMED CT and reused by every lab
(plan §5.4, implementation guide §22.9). Each lab's own test names are mapped onto it with the
mapping tool, and its pathologist approves each mapping.

The server loads `tests.csv` at start-up and refuses to start if a row is invalid or if a test it
has already imported has changed. It is empty until the pathologist adviser reviews the first
tests, highest-volume first (plan §9.2).

## Columns

| Column | Holds |
|---|---|
| `code` | Our stable code for the test, such as `HB`: capitals, digits and hyphens. Never reused |
| `release` | The release that published the row, `YYYY.MM.N` |
| `name` | The name staff see |
| `loinc` | The LOINC code, with its check digit |
| `ucum_unit` | The UCUM unit; empty for a test with no unit, such as a blood group |
| `specimen_snomed` | The specimen's SNOMED CT concept ID, with its check digit |
| `specimen_name` | The specimen's name |
| `methods` | Typical methods, separated by `\|` |
| `synonyms` | Other names labs use, separated by `\|`. An imported lab name that matches one exactly is suggested |
| `source` | Where the mapping comes from, such as `LOINC 2.81` |
| `approved_by` | The pathologist who approved the row (clinical logic needs approval: CLAUDE.md) |
| `approved_on` | When, `YYYY-MM-DD` |

## Changing the catalogue

Add rows; never change or remove a published one. A published test that is wrong gets a new code
in a new release, and labs map onto that. Every change goes through review, with the
pathologist's approval recorded in the row.

The licence notices for LOINC and SNOMED CT are in `NOTICE.md`, which ships with the server.

## Locally

`./dev` runs the server with `tools/dev/demo-base-catalogue.csv` instead (application-dev.yaml):
a few common tests, so the mapping tool can be tried before the first reviewed release. No
pathologist has reviewed it, every row says so, and none of it is ever copied here.
