# ADR-001: Language and framework

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §7, §7.1–§7.3, §12.2 rule 8; implementation guide v1.0 §1, §2 row 16, §5.6

## Context

One developer builds and maintains Lab OS, so one language across most of the code matters (plan §7.1). Lab OS is a validated system: ISO 15189 requires re-verification after every platform upgrade, so fewer forced upgrades matter (plan §7.1). The core needs mature libraries for FHIR, HL7 v2, long-term PDF signatures and identity, and Lab Connect must share parsers and models with the server (plan §7.1). The stack was confirmed in plan v1.1 and v1.2 (plan §7).

## Decision

- Backend and Lab Connect: Kotlin on the current Java LTS (Temurin or Corretto), with Spring Boot, Spring Modulith and Spring Security. Java code can be mixed in freely (plan §1, §7.3).
- Web: TypeScript and React (plan §1, §7.3).
- Android: native Kotlin with Jetpack Compose, and a shared Kotlin module that becomes Kotlin Multiplatform when iOS arrives (plan §1, §7.3).
- The server runs Spring MVC on virtual threads. No WebFlux or coroutines on the server. jOOQ over JDBC, with HikariCP (guide §2 row 16, §5.6).
- Major lines: Java 25 (LTS), Kotlin 2, Spring Boot 4, Spring Modulith 2, PostgreSQL 18, React 19. Exact versions are pinned (guide §1).
- Java stays on LTS releases only (plan §12.2 rule 8; guide §1).
- Rejected: TypeScript/Node, Go, Python and C#/.NET for the backend; Flutter and React Native for mobile (plan §7.2).

## Consequences

- The server, Lab Connect and the Android app are all Kotlin. Only the web UI is TypeScript (plan §7.1).
- JVM-native libraries are available: HAPI FHIR (so ABDM profile checks can run in CI), HAPI HL7v2, EU DSS, Keycloak, and NHA's Spring Boot ABDM wrapper (plan §7.1).
- Static types, null-safety and sealed classes let the compiler check the sample and report lifecycles as state machines (plan §7.1).
- Java LTS releases and Spring's long support windows mean far fewer forced upgrades (plan §7.1). Patch releases are taken monthly and minor releases within three months, each after a full validation run (guide §1).
- Blocking code stays simple and fits JDBC and jOOQ (guide §2 row 16). Virtual threads handle thousands of simultaneous API and Lab Connect connections (plan §7.1).
- Lab Connect shares the ASTM/HL7 parsers and models with the server (plan §7.1).
- TypeScript/Node, the developer's usual stack and fastest start, is given up for the backend (plan §7.2).
- Native Android gives smaller APKs on low-end phones and better camera, scanner and offline handling. iOS can come later through Compose Multiplatform (plan §7.2).
