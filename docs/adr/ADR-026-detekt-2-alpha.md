# ADR-026: detekt 2.0 alpha, without type resolution in the check

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** records a tool choice under implementation guide §5.3 ("ktlint and detekt run in CI, and warnings fail the build")

## Context

The server builds with JDK 25 and Kotlin 2.4. detekt 1.x runs on neither. detekt 2 is the first line that does, and it is still in alpha.

detekt can run in two modes: on the sources alone, or with type resolution, which adds rules that need the compiler's types.

## Decision

- Use detekt 2.0 alpha (`2.0.0-alpha.8` today), and move to 2.0.0 when it is released.
- `./gradlew check` runs detekt on the sources alone, over the server's main, test and dev sources and every library, and any finding fails the build.
- Type-resolution runs (`detektMain`) are not part of the check yet. They report findings in the current code, some real (redundant calls, implicit platform types) and some not (`Void` that Java scheduling APIs require).

## Consequences

- Lint runs on the toolchain the plan requires. An alpha can have false positives, or miss problems, and an upgrade may change its findings.
- Adding type-resolution rules to the check is a separate decision: fix or justify each current finding, then make `check` depend on the type-resolution tasks.
