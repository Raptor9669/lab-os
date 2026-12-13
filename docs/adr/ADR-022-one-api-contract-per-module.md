# ADR-022: One API contract document per module

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §7.1 ("a root file plus one folder per module", bundled into one file)

## Context

Guide §7.1 describes the staff API as one root OpenAPI file with a folder per module, which Redocly bundles into a single document. CI then generates the Kotlin server interfaces and the TypeScript client from that bundle.

Generated from one bundle, every module's interfaces and models land in one package. Any module could then use another module's request and response types, which is the coupling Spring Modulith is there to stop (guide §5.1).

## Decision

- Each module has one complete OpenAPI document, `contracts/openapi/<module>/<module>.yaml`. Shared parameters, responses and schemas, such as problem details and paging, live in `contracts/openapi/common/` and are referenced from there.
- Redocly lints each document with the same rules (`contracts/redocly.yaml`).
- Each document generates its own server interfaces and models, into `com.labos.<module>.internal.web.api`, so only that module can use them. The build finds the modules by their folders.
- orval generates one TypeScript client per module (`@labos/api-client/<module>`).
- oasdiff compares each module's document with its earlier version (`tools/ci/contract-compatibility.sh`).

## Consequences

- The module boundary holds in generated code as well as in written code.
- A module's contract can be read, reviewed and versioned on its own.
- There is no single bundled document. If an outside consumer needs one, Redocly can bundle the modules on demand.
- A change to `common/` touches every module's contract, and oasdiff checks each of them.

**If accepted:** update guide §7.1 and the `contracts/openapi/` line in §3.
