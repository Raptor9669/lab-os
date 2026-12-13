# ADR-003: The cloud as system of record, with Lab Connect at the edge

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §3.9, §6.1 principle 5, §6.2–§6.6, §7.2, §11, §13; implementation guide v1.0 §2 rows 12–13, §11.2, §11.4, §11.5

## Context

Labs must keep working through internet and power outages (plan §11). A full edge server in every lab, as in plan v1.1, means too much hardware cost for small SaaS customers and too much sync work for one developer (plan §7.2). Analyzers in Indian labs are mixed fleets that speak ASTM or HL7 v2, often over RS-232 (plan §11).

## Decision

- The cloud is the system of record and owns every record (plan §6.1 principle 5, §6.4).
- Lab Connect is an agent on an existing Windows or Linux lab PC. It handles analyzers, label and report printers, and a local buffer. It owns nothing permanently: it buffers and forwards (plan §6.1 principle 5, §6.3).
- It keeps only an encrypted buffer, deleted once forwarded, and a cache of pending orders so host query still works during an outage (plan §6.4; guide §11.4).
- Its link to the cloud is outbound only, over mTLS, and resumable (plan §6.2, §6.3): one WebSocket over TLS on port 443, with a certificate per device (guide §11.2).
- Report authorisation and delivery wait for the connection (plan §6.4).
- The browser never talks to Lab Connect. Print and sign commands go through the cloud (guide §2 row 12).
- Analyzer drivers are built in layers: transport, framing, message, dialect and test mapping. The test-code mapping lives in the cloud, for each tenant (guide §2 row 13, §11.5).
- A full edge server is a later tier, on demand, only for large labs that must run fully offline (plan §6.3).

## Consequences

- During an outage, analyzers keep sending results into the buffer, host query uses cached orders, and the front desk uses the downtime kit. Everything syncs on reconnect (plan §6.3, §3.9).
- Full offline operation needs the edge-server tier (plan §6.6).
- The proposed buffer target is at least 72 h of analyzer results, with nothing lost on reconnect (plan §6.6).
- A failed Lab Connect PC is reinstalled on any PC in minutes, because it holds only a buffer and its configuration comes from the cloud (plan §13).
- UUIDv7 IDs, per-site bill series, outbox events and idempotent APIs keep the edge server possible later without rework (plan §6.3).
- Browsers restrict websites from reaching local devices; routing through the cloud avoids that, and every print and sign command is audited (guide §2 row 12).
- Many new analyzer models need configuration, not code: a dialect file, a replay recording and its golden output (guide §2 row 13, §11.5).
- Lab Connect runs as a restricted service with no inbound ports, takes signed, staged auto-updates, and uses a per-device certificate the lab admin can revoke (plan §6.5).
