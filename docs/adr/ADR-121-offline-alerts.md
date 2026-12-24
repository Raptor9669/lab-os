# ADR-121: Offline alerts for a site's Lab Connect PC

- **Status:** Proposed
- **Date:** 2026-12-22
- **Changes:** implementation guide §11.2, §22.1 and §22.6. Requirement REQ-CONN-012

## Context

The guide says the cloud alerts the lab admin when a device stays offline during working hours. Until now the
Lab Connect page showed it as offline, and nobody was told. A lab's working hours were not kept anywhere.

## Decision

1. **Each site names one email address, the days it opens and its hours**, on the Lab Connect page. The lab
   admin sets them, with the new permission `connect.offline-alert.manage`. A site without an address alerts
   no one, and the page says so.
2. **Hours are in IST.** Closing at or before the opening time is on the next day, so a site may work past
   midnight; the same time twice is open all day.
3. **An agent offline for 10 minutes while its site is open sends one email** for each time it goes quiet. One
   that went quiet overnight is reported 10 minutes after the site opens. Signing helpers aren't watched: a
   signatory's laptop is often off.
4. **Each device has its own scheduled task**, started at its hello and kept in the database, so it outlives
   the server the device was connected to, and no job looks across labs. It stops when the device is revoked.
5. **The email goes through `integration`**, as other messages do, so `connect` may now use that module. It
   names the lab, site, PC and time, and no patient.

## Consequences

- An outage of Lab OS itself makes every device look offline. The task runs on the same servers, so it can't
  run during that outage; devices reconnect within a minute or so of its end, well inside the 10 minutes.
- A lab that never sets an address is never told. Setting it is a step of onboarding.
- Holidays aren't kept, so a site closed for one gets an email if its PC is switched off.

## Alternatives considered

- **Emailing every lab admin.** Rejected: the person who can walk to the PC is often not the admin.
- **One job looking at every device.** Rejected: it would have to read across labs.
- **SMS or WhatsApp.** Left out: they need registered templates, and their providers aren't chosen yet.
