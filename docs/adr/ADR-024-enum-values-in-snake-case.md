# ADR-024: API enum values are lower-case snake_case

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** adds a rule to implementation guide §7.2

## Context

Guide §7.1 gives JSON fields in camelCase, but says nothing about the values of enums. The first contracts needed multi-word values, such as the reasons a patient may be a duplicate.

## Decision

- Enum values in the API are lower case, with words joined by underscores: `female`, `estimated`, `shared_mobile`, `close_birth_year`.
- The database stores the same codes, so a value reads the same in the API, the tables, the audit trail and the i18n keys (`matches.reasons.shared_mobile`).

## Consequences

- One spelling of each value everywhere, with no mapping layer between the API and storage.
- Field names (camelCase) and enum values (snake_case) look different, which is deliberate: a value is data, not a name.
- Renaming a value is a breaking change, and oasdiff reports it as one.

**If accepted:** add the rule to guide §7.2.
