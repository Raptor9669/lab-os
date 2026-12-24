# ADR-107: Which forwarded headers the server believes

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** ADR-031 and ADR-049 (whose consequences left this open), implementation guide §11.2
  and §15. Builds on ADR-035 (the ops console's host). Requirement REQ-SEC-011

## Context

The server runs behind load balancers (ADR-009), so the address, scheme and port a client used reach
it in `X-Forwarded-*` headers. It read them with Spring's filter, which believes them from anyone and
takes the first `X-Forwarded-For` entry. The load balancer adds its own entry last and keeps what
the client sent before it, so a client could write any address it liked. Two things rest on what
these headers say:

- **Rate limits** on patient pages, verification pages, enrolment and pairing count by address. A
  client that names a new address each time is never limited.
- **The host** decides which application answers (ADR-035). The filter also believed
  `X-Forwarded-Host`, so a request to the staff web's host could reach the ops console's security.

The Lab Connect channel already read the last entry by itself, to be sure where a signing helper is
(ADR-049).

## Decision

**Tomcat reads the headers, only from the load balancers.** `server.forward-headers-strategy` is
`native`, and `LABOS_TRUSTED_PROXIES` names the load balancers' subnets as CIDR ranges. On a
connection from anywhere else the headers are ignored. On one from a load balancer, the address is
the last entry that isn't a trusted proxy: the one the load balancer saw.

**Every environment names its proxies.** There is no default: a server that isn't told doesn't
start. Tomcat's own default trusts every private address, which is wider than the load balancers.

**No forwarded host.** `X-Forwarded-Host` is never read. An AWS load balancer passes the `Host`
header on unchanged and doesn't send that one, so when it arrives a client wrote it.

**The channel reads the same address.** `DeviceHandshake` takes the request's address and no longer
reads headers itself, so there is one rule for the whole server.

## Consequences

- The load balancers' subnets are configuration that must follow the network: when they change,
  `LABOS_TRUSTED_PROXIES` changes with them. A subnet left out makes every client look like the
  load balancer, so its clients share one rate limit, which shows quickly and fails closed.
- A proxy added in front of the load balancer, such as a CDN, must be listed too, or its address is
  taken for the client's.
- The server's own network must still accept connections only from the load balancers. This rule
  protects what the headers say, not who may connect.
- It still has to be tried behind the real load balancers once the production infrastructure
  exists; `ForwardedHeadersTest` checks it against the server over HTTP.

## Alternatives considered

- **Keeping Spring's filter and having the load balancer drop the client's headers.** An AWS load
  balancer can replace `X-Forwarded-For` or append to it. The safety would then rest on a setting
  outside the code, and no test here would notice it missing.
- **Reading the last entry in our own filter.** That is what the channel did. Tomcat does it already,
  handles more than one proxy, and is maintained by others.
