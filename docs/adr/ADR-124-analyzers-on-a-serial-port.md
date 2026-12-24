# ADR-124: Analyzers on a serial port

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-043, implementation guide §11.5, §22.14. Requirement REQ-INST-014

## Context

ADR-043 left RS-232 until an analyzer needed it. Older analyzers at small labs have only a serial port.

## Decision

1. **A third link mode, `serial`,** beside `connect` and `listen`, with the PC's port, baud rate, data bits,
   parity, stop bits and flow control. They are the analyzer's own settings, copied from its screen.
2. **The agent opens the port with jSerialComm** (Apache-2.0 or LGPL). Both protocols talk over the same `Line`
   as TCP, so nothing above it changes.
3. **Only serial ports can be named:** `COM1` to `COM999`, or `/dev/tty…`, `/dev/cu.…` and `/dev/serial/by-id/…`.
4. **One analyzer to a port of a device.**
5. **A silent line isn't an error.** RS-232 can't tell an analyzer that is off from one with nothing to say. A
   port that has gone, such as an unplugged adapter's, is retried every 5 seconds.
6. **The protocol stays version 1,** since no agent has shipped.

## Consequences

- Wrong line settings show as noise or silence, not as an error. Interface validation (REQ-INST-009) finds them.
- The tests play an analyzer over the operating system's pseudo-terminal, which has no wires: parity, flow
  control and Windows' COM ports are **not tested until a real port is**.
- A serial-to-Ethernet converter still works as a TCP link.
