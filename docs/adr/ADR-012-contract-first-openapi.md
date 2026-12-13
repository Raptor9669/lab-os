# ADR-012: Contract-first OpenAPI, with idempotency keys and problem details

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §6.3, §7.3, §12.2 rule 3; implementation guide v1.0 §2 row 8, §7.1–§7.3

## Context

Contracts come first. OpenAPI is used internally, validated in CI, versioned and given deprecation windows (plan §12.2 rule 3). Retries and double-clicks must never duplicate a bill (guide §2 row 8). Idempotent APIs also keep the later edge server possible (plan §6.3).

## Decision

- The staff API is written first, in `contracts/openapi/`, and Redocly lints and bundles it (guide §7.1).
- CI generates the Kotlin server interfaces, which the controllers implement, and the TypeScript client with TanStack Query hooks (guide §2 row 8, §7.1; plan §7.3).
- `oasdiff` compares the contract with the last release. A breaking change fails the build unless the PR is labelled `breaking-change` and carries a deprecation note (guide §7.1).
- Every POST that creates something requires an `Idempotency-Key` header (guide §2 row 8, §7.2).
- Errors are RFC 9457 problem details, with a stable `code`, an English `title` and an `i18nKey`. Never stack traces or SQL (guide §2 row 8, §7.2).

## Consequences

- The server stores the key, a hash of the request and the response for 72 hours, in the same transaction as the work. The same key and body return the stored response (guide §7.2).
- A key reused with a different body returns 422. A key whose request is still in progress returns 409 (guide §7.2).
- Every operation has an `operationId`, an `x-permission`, problem-details errors, and paging if it returns a list. A server test checks runtime permissions against `x-permission` (guide §7.1).
- Updates require `If-Match` with the row version as ETag. A mismatch returns 412 (guide §7.2).
- Another tenant's resources return 404, so their existence never leaks (guide §7.2).
- The staff web ships in the server image, so `/api/v1` can change within these rules. Separately installed clients must work one server version back and one forward (guide §7.3).
