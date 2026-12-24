# ADR-043: Analyzer interfacing: ASTM, the order cache, results kept until acknowledged, and approved mappings

- **Status:** Proposed
- **Date:** 2026-12-15
- **Changes:** implementation guide §11.4 (the agent's buffer and order cache, until the Windows
  packaging), §11.5 (dialects as data, and which layer runs where), §11.6 (the first recordings are
  synthetic), §22.1 (`instruments` depends on `orders`), §22.6 (the device outbox) and §22.14 (what
  `instruments` owns and offers in iteration 1.3). Builds on ADR-003 (Lab Connect at the edge),
  ADR-041 (samples) and ADR-042 (devices and the channel)
- **Changed by:** ADR-144, under which one code may serve several tests, and dropped work leaves the order cache

## Context

Iteration 1.3 (guide §20.1) imports results from the pilot's haematology analyzer: host query,
result import, and the `instruments` module. Guide §11.5 layers a driver into transport (RS-232
or TCP), framing (CLSI LIS01-A2, formerly ASTM E1381), messages (CLSI LIS02-A2, formerly ASTM
E1394, in a shared `libs/astm`), a dialect for each model as configuration, and test mapping in
the cloud. Guide §11.4 keeps results in an encrypted buffer on the PC for at least 72 hours and
answers host queries from a cache of pending orders. Guide §22.14 has `instruments` own analyzers,
test mappings, instrument messages with their raw frames, the order cache, unmatched results and
interface validation, and requires that every value keeps its raw frame and exact text, a value
maps to a test only through an approved mapping, an unknown sample ID is queued and never
dropped, and results reach patients only once the interface is validated. Plan §5.3 allows 1, 5
and 15 analyzer interfaces on Solo, Lab and Chain.

The pilot's analyzer inventory (plan §14, question 2) hasn't arrived, so its make, model, port,
protocol and quirks are unknown, and nothing has been captured from it.

## Decision

**`libs/astm`.** A Kotlin library whose only dependency is Jackson, for its dialect file, which the
agent uses and the server can:

- *Framing (LIS01-A2).* Frames of at most 240 characters of text: STX, a frame number from 1 to 7
  and then 0, the text, ETB for an intermediate frame or ETX for the last of a record, a two-digit
  hexadecimal checksum, CR LF. A receiver that answers ENQ, checks each frame's checksum and
  number, ACKs it or NAKs it, ignores a repeated frame, and gives up a message after 30 s of
  silence. A sender that sends ENQ, waits 15 s for each reply, sends a frame at most six times,
  ends with EOT, and yields when the instrument sends ENQ at the same time, as the host must.
- *Records (LIS02-A2).* The delimiters come from the header record. A record is read into fields,
  repeats and components, with the escape sequences undone, keeping the record's text. H, P, O, R,
  C, Q and L records are recognised, and records are written for the answers the host sends.
- *Dialects as data.* A dialect names where a model puts each thing: the sample ID, the test code,
  the value and so on. The library has one dialect, `lis02-a2`, with the standard's own positions.
  A model's dialect is added once a recording of it exists; code is written only for a real quirk.

**The agent.** Each analyzer is reached over TCP: the agent connects to the analyzer, or listens on
a port and accepts the analyzer's address only. Serial ports came with ADR-124, and HL7 v2 with
ADR-125. For each analyzer the agent runs one link, which:

- answers a host query (a Q record) from its order cache: a header, then a patient and an order
  record for each sample it knows, with the analyzer's codes for the sample's tests, and a
  terminator; or a terminator saying it has no information;
- keeps every message it receives, with its frames as received and what the dialect reads from it,
  in a file of its own in the agent's folder, before anything else, and sends it to the cloud as an
  `analyzer.message`. The file is deleted once the cloud acknowledges the message as done, and
  moved aside, never deleted, if the cloud refuses it.

The order cache is kept on disk too, so host query works while the internet is down, and an entry
is dropped at its expiry. Until the Windows packaging (guide §11.4), these files are encrypted only
in the sense the device key is: they are in the agent's folder, which only its user can read. The
SQLite buffer encrypted with Tink and a DPAPI-protected key replaces them then; until it does, a
lab's PC must use full-disk encryption (BitLocker), which onboarding checks.

**Protocol version 1, extended.** Three message types are added, which an agent from before them
acknowledges as failed, as for any type it doesn't know:

- `analyzers` (cloud to agent): every analyzer the device reaches, with its link and its dialect.
  It replaces the last one the agent had.
- `order.cache` (cloud to agent): order-cache entries, each an analyzer, a sample ID, the
  analyzer's codes for the sample's tests, and when it expires. An entry replaces the one for the
  same analyzer and sample.
- `analyzer.message` (agent to cloud): one message from an analyzer: its frames as received, in
  base64, and the results and host queries the dialect read from it, each value as its exact text.

**`connect`.** Other modules queue messages for a device through `DeviceMessages`, in their own
transaction; `connect` sends them as it sends print jobs, after the commit, at hello and on its
sweep, resends them until they are acknowledged, and expires them. A queued message with a key
supersedes a waiting one with the same key, so only the latest `analyzers` is sent. An
`analyzer.message` from a device goes, once, through the device's inbox, to the `instruments`
module, in the same transaction; the device gets `done` once it is stored, and `failed` if it names
an analyzer that isn't the device's.

**`instruments`.**

- *Analyzers.* The lab admin adds an analyzer on a device: its name, make and model as the lab
  knows them, its link, and its dialect. The plans that include the feature
  `instruments.analyzers` count the analyzers that aren't retired against the limit
  `instruments.analyzer-interfaces` (plan §5.3: 1, 5 and 15, and Enterprise by contract). A new
  analyzer is being validated.
- *Mappings.* The lab admin maps an analyzer's code to one parameter of one of the lab's tests; a
  signatory approves the mapping, which then never changes, and a mapping is retired to change it.
  Only approved mappings are used, for the order cache and for results.
- *The order cache.* When a sample is accepted (ADR-041), `instruments` keeps its sample ID, its
  visit and the tests of its order items, with the parameters each test's version measures: the
  event carries each order item's test version, which `instruments` reads from the catalogue, so
  it needs nothing of `orders` but the order item's ID. It queues an `order.cache` entry for each analyzer at
  its site that has approved mappings for any of its tests, with the analyzer's codes, expiring
  72 hours after acceptance. An analyzer that is added, moved or given a newly approved mapping is
  sent the entries of the samples accepted in the last 72 hours.
- *Messages and results.* Every `analyzer.message` is kept with its frames and what was read from
  it. Each result in it gets one outcome: *received* when its sample was accepted, its code has an
  approved mapping and the mapped test is one the sample carries; *unmatched* when the sample ID is
  unknown, which puts it in the unmatched queue; *unmapped*; *not ordered*; *quality control* for a
  QC sample; or *held* while the analyzer's interface is being validated. A result in the
  unmatched queue stays there until a technologist assigns it to its sample, which matches it
  again, or dismisses it with a reason (ADR-044); it is never deleted. Only a received result
  is announced, with `InstrumentResultReceived`, carrying IDs only; the results module reads the
  value from `instruments`.
- *Interface validation.* A signatory approves the interface validation of an analyzer with at
  least one approved mapping, recording the evidence, and the analyzer goes live. Results the
  agent received before then never reach a patient, even when they arrive later. A new dialect
  sends a live analyzer back to validation, since its interface is no longer the one validated.

**The corpus.** `tools/replay/corpus/<name>/` holds each recording and its golden output, and the
agent's tests replay every recording through a real link. Until the pilot's analyzer is captured,
the corpus holds only recordings written from the CLSI standards, marked synthetic in their name
and their README, and never presented as any model's traffic. A real capture is scrubbed of
patient data before it enters the repository (guide §11.6).

## Consequences

- Host query and result import can be built, tested and replayed before the pilot's analyzer is
  known; adding it is a dialect, a recording and its golden output, unless it has a quirk.
- An analyzer that speaks HL7 (ADR-125) or has only a serial port (ADR-124) is reached too.
- Results are never lost to an outage or a crash once the agent has received them, at the cost of
  a file on the PC until the cloud has them. The files hold sample IDs and values, and whatever
  else the analyzer sends, such as a name typed on it, so they are personal data on the PC.
- Until the Windows packaging, a lab's buffer is protected by the PC's disk encryption and the
  folder's permissions, not by a key of its own.
- A result reaches the results module only through an approved mapping and a validated interface,
  as NABL 112A's interface validation requires, and every value can be traced to the frame it came
  in.
- Matching uses only the sample ID, so a sample tested at another of the lab's sites still matches;
  routing samples between sites comes with hub and spoke.
- An analyzer link is plain TCP on the lab's network, as analyzers speak it, like the link to a
  label printer: Semgrep's rule against unencrypted sockets flags both, and the lab's network is
  what protects them.
- `libs/astm` and `libs/connect-protocol` are libraries in the `com.labos` namespace that both
  `connect` and `instruments` use, so the modularity test leaves their packages out rather than
  take one for a module and the other for part of `connect`.
