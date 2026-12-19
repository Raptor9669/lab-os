# ADR-096: Performance tests

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §13.2 (the performance layer), §2 (the repository's tools),
  REQ-PERF-001 to REQ-PERF-003. Builds on ADR-095 (the validation pack)

## Context

Plan §6.6 proposes targets to confirm in Phase 0: barcode scan to screen in under 500 ms over the
internet, one report rendered and signed in under 5 s, and a batch of 100 in under 2 minutes, for
about 50,000 samples a day across the platform. Guide §9.3 turns the first into a server target:
"the lookup endpoint answers in under 150 ms at the 95th percentile". Guide §13.2 names Gatling for
"scan to screen, batch signing, the morning peak", and plan §9.4 lists performance tests in the
go-live kit.

A load test means little on a laptop. The numbers that count come from staging, sized like
production. But the tests have to exist, run, and fail when a target is missed, before staging can
run them.

Staff sign in through Keycloak, with server-side sessions (ADR-015). A load test must not open a way
around that.

## Decision

**Gatling, in `tools/performance`.** Simulations in Kotlin, run on demand against a running server
with `./gradlew :tools:performance:gatlingRun`, never in `check`. Gatling 3.16.1.

**Staff sign in as they always do.** The simulations use the sessions the end-to-end tests'
sign-in setup remembers (`web/e2e/.auth`), with their CSRF token. The server has no load-test
account, token or switch.

**Two simulations, each failing when it misses its target:**

- **The morning peak.** Walk-ins arrive at a steady rate after a ramp. Each one is an invented
  patient registered, a visit made for the lab's tests, its labels made, the bill made and paid in
  cash: the desk's five calls. Every call answers within 500 ms at the 95th percentile, and none
  fails. The platform's target is about 25,000 visits a day, three fifths of them between 7 and 11
  in the morning: about 1 a second. Staging runs 3 a second for 30 minutes, three times that.
- **Scan to screen.** The desk labels 50 walk-ins' samples, then scans them round and round. The
  lookup answers within 150 ms at the 95th percentile (guide §9.3), and none fails. Staging runs 50
  scans a second for 10 minutes.

The rate, the duration, the server, the site and the tests come from environment variables, with
defaults for a developer's machine.

**Batch signing is measured by hand.** Signing needs a real DSC token, its PIN and the CA's
time-stamping service, which no simulation can stand in for. The quality manager or the
signatory signs a batch of 100 reports on staging with a real token, and the release records the
time from the PIN to the last report signed. The validation pack lists it with the requirements a
person checks (ADR-095).

## Consequences

- The targets become checks that pass or fail, not promises.
- The load tests add to the demo lab's data, as the end-to-end tests do. Staging runs them against
  a tenant of their own.
- The targets stay proposals until staging measures them, as plan §6.6 says.
- Gatling and its libraries reach only `tools/performance`, never the server.
