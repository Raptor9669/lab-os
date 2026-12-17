# ADR-060: Fast user switching on shared PCs

- **Status:** Proposed
- **Date:** 2026-12-17
- **Changes:** implementation guide §8.3 (how a shared PC is enrolled, what a shift is, and what
  a PIN session may do), §22.3 (`shared_device` and `device_shift`). Builds on ADR-031 (tokens
  that carry their tenant) and REQ-SEC-006 (signing out ends the Keycloak session)

## Context

Guide §8.3: the lab admin enrols each shared PC once, which ties a device record to a long-lived
cookie. Each user signs in fully on that PC at the start of their shift; switching back to them
needs only their 6-digit PIN until the shift ends. PINs are hashed with Argon2id, five wrong tries
lock the PIN until the next full sign-in, and every action records the real user.

A front desk has two or three people at one PC, each stepping away and back many times a shift.
A full sign-in with a one-time code each time is what makes people share one account, which loses
the individual audit trail the plan depends on.

## Decision

**Enrolling.** On the PC itself, the lab admin (`platform.device.manage`) names it and picks its
site. The server keeps a `shared_device` row and sets the `LABOS_DEVICE` cookie: the lab's ID and
128 random bits, in the format of patient links (ADR-031), so the server sets the tenant before
its first query and row-level security applies. Only a SHA-256 of the token is stored. The cookie
is HttpOnly, Secure, SameSite=Strict, lives 400 days (the most browsers keep), and is sent only to
`/api/v1/platform/this-device`. A retried enrolment issues the same device a fresh token, because
a stored response can't replay a cookie. The admin retires a PC from the list, which ends its
shifts; its cookie then opens nothing.

**A shift.** After a full sign-in on an enrolled PC (password and second factor, REQ-SEC-007),
the staff web asks the person to set a PIN for this PC. That opens a `device_shift`: who, which
PC, the PIN's Argon2id hash (OWASP's parameters: 19 MiB, 2 passes, 1 lane), and when the shift
ends, which is when the full sign-in's session would end (12 hours). Setting a PIN again, after a
later full sign-in, replaces the shift and clears any lock. A PIN is six digits, not one digit
repeated and not a run such as 123456. Only a session from a full sign-in may set one.

**Switching.** *Switch user* signs out as REQ-SEC-006 does, Keycloak included, but keeps the
shift. With no session, the staff web asks the PC who is on shift: the names of the people with
an open shift, and nothing else. Choosing one and typing their PIN starts a new session as that
person, under a new session ID. *Sign in as someone else* asks Keycloak for every factor again,
so nobody else's Keycloak session ever lingers on the PC. *End my shift* ends the shift and signs
out.

**Wrong PINs.** The shift's row is locked while a PIN is checked, so tries never race. A wrong PIN
counts; the fifth locks the shift's PIN until its owner signs in fully and sets one again. The
count and the lock commit even though the request fails. Each try, right or wrong, is audited:
a wrong one as the PC, a right one as the person.

**What a PIN session is.** The same staff session, for the same person and lab, with the same
permissions, ending when their full sign-in's session would have ended. It is recorded as that
person, so the audit trail stays individual. A PIN never signs a report: that still needs the
signatory's DSC PIN or eSign OTP. A PIN session can't set a PIN or choose another lab, and a
person who has been deactivated can't unlock.

**Scope.** `x-permission: shared-device` marks the two operations that need no staff session,
reading who is on shift and unlocking, because the PC's cookie is their credential.

## Alternatives considered

- **Keep each person's session alive in the background and switch between them.** One browser
  holds one session cookie; keeping several means tokens for absent people sitting in the PC.
- **PIN in Keycloak.** Keycloak has no per-device credential, and a PIN valid everywhere is a
  weak password.
- **Lock after time with no device record.** Anyone at any PC could then unlock with a PIN.

## Consequences

- An enrolled PC tells anyone at it the names of the people on shift there. That is the lab's own
  front desk, and no patient data.
- A stolen cookie is as good as being at the PC, until the admin retires it, and still needs a PIN.
- Sessions started with a PIN end at the same time as the full sign-in they came from, so a shift
  never outlasts the 12-hour limit (guide §8.2).
