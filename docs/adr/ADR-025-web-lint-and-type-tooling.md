# ADR-025: TypeScript 6.0 and the jsx-a11y-x plugin for ESLint 10

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** records two tool choices under implementation guide §9.2

## Context

The web workspace is linted with ESLint 10 and type-aware typescript-eslint rules, and accessibility is checked in the editor as well as with axe (guide §9.3). Two tools lag ESLint 10:

- typescript-eslint supports TypeScript below 6.1.
- `eslint-plugin-jsx-a11y` does not support ESLint 10.

## Decision

- TypeScript is pinned to 6.0, the newest version typescript-eslint supports. It moves when typescript-eslint does.
- Accessibility linting uses `eslint-plugin-jsx-a11y-x`, the fork of `eslint-plugin-jsx-a11y` that the eslint-community organisation maintains for ESLint 10, with its strict configuration.

## Consequences

- Type-aware lint rules and the accessibility rules both run, in the editor and in CI.
- The fork has a smaller community than the original. If the original adds ESLint 10 support, switching back changes only the plugin import in `eslint.config.js`.
