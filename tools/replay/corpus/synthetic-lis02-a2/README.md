# synthetic-lis02-a2: synthetic recordings, not captured from any analyzer

These recordings were written by hand from CLSI LIS01-A2 and LIS02-A2 for Lab OS's tests
(ADR-043). They are not captured from any analyzer, and they are not any make or model's
traffic: the header names the sender `SYNTHETIC`, and every value and sample ID is made up. They
hold no patient data.

They exercise the `lis02-a2` dialect, which places each field where the standard does:

- `cbc-results.astm`: a blood count for one sample, with a frame whose checksum is wrong and is
  sent again, and a comment record longer than a frame; then a quality-control sample.
- `host-query.astm`: a host query for a sample the order cache has, answered with the analyzer's
  codes for its tests, and one for a sample it doesn't have, answered with "no information".

## The format

`manifest.json` names the dialect, the agent's clock and time zone for the replay, and each
session's recording, golden output and the order-cache entries the agent has before it starts.

In a recording, each line is `A` for what the analyzer sends or `H` for what Lab Connect, as the
host, must send back, then the bytes, with each control character written as its name in angle
brackets, such as `<STX>`. Lines starting with `#` are comments. The replay test feeds the `A`
lines to the agent's analyzer link and checks that it sends the `H` lines, byte for byte and in
order; the golden JSON is every message the agent keeps for the cloud, as it read them.

A recording captured from a real analyzer goes in a folder named for its make and model, once
every name, patient ID, date of birth and free text in it is replaced with made-up values
(guide §11.6).
