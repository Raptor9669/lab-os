# ADR-122: The agent's encrypted buffer

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-043, implementation guide §11.4. Requirement REQ-INST-013

## Context

The agent kept unsent analyzer messages and its order cache as plain JSON files that only its user could read.
They hold sample IDs and results. The plan (§6.4, §6.6) and the guide (§11.4) ask for an encrypted SQLite
buffer.

## Decision

1. **One SQLite file, `buffer.db`,** holds the unsent messages and the order cache. A message is on the disk
   before the analyzer is told it is safe: the write-ahead log is synced at each commit.
2. **Each payload is sealed with AES-256-GCM** by a Tink key made on that PC, with the message's ID as
   associated data, so one can't be put in another's place.
3. **The operating system protects the key.** On Windows, DPAPI: only the account the agent runs as, on that
   PC, can open it. Linux and macOS offer a service nothing like it, so there the key is in a file only the
   agent's user can read, as the device's own key is. Such a PC needs an encrypted disk.
4. **A stored message is deleted**, and SQLite overwrites what it deletes. A message the cloud refuses, or one
   that can't be opened, is set aside with its reason and never deleted.
5. **A buffer that can't be opened is moved aside whole**, into `buffer-unreadable-<time>`, with an error in
   the log, and a new one starts. The analyzers go on being heard.
6. **`lab-connect refused` lists the messages set aside**, and exports them for support. It never moves the
   buffer, so running it from the wrong account does no harm.

## Consequences

- The IDs, states, reasons and times of messages can be read in the file; nothing of a patient can.
- Moving the buffer to another PC doesn't work on Windows. If a PC fails, its unsent messages are lost to it,
  and the analyzers send them again from their own memory.
- Overwriting deleted data can't be relied on for solid-state disks. The encryption is what protects it.
- DPAPI is tested only on Windows, and no build runs there yet.
- The agent hasn't shipped, so files of the old kind aren't read.

## Alternatives considered

- **SQLCipher.** Rejected: it needs its own native build, and the guide already chose Tink.
- **Encrypting the JSON files.** Rejected: SQLite gives an atomic, ordered queue.
