# ADR-045: Rule-packs, and the details a site's documents print

- **Status:** Proposed
- **Date:** 2026-12-16
- **Changes:** implementation guide §5.7 (how rule-packs are validated and which fields they carry
  now) and §22.3 (a site follows its state's newest pack until sites are moved between versions;
  its address and registration number). Builds on plan §4.1, §4.6 and §4.8
- **Changed by:** ADR-135, which adds the site's GSTIN and prints the registration on bills; ADR-146, under which a
  site's state can be corrected

## Context

Iteration 1.4 (guide §20.1) prints the first reports. Plan §4.1 requires a lab registered under
the Clinical Establishments Act, or a state's own act, to print its registration details on reports
and bills; plan §4.6 lists the Delhi NCR pilot's regimes: Haryana and Uttar Pradesh have adopted
the Act, and Delhi has no lab-registration law in force. Guide §5.7 puts such rules in versioned
rule-packs that code reads through `RulePacks.forSite(siteId)`, never by state name, and has a site
point to its pack version. Until now no rule-pack existed, and a site had no address.

## Decision

**Rule-packs are files in the repository.** Each version is a YAML file at
`rulepacks/<id>/<version>.yaml`, built into the server like the base catalogue, with its ID,
version, name, the states it
covers, the sources it rests on, and the rules it sets. Iteration 1.4 ships four:

- `in-national/2027.1`: the national rules, covering no state of its own;
- `in-dl/2027.1`: Delhi, which extends the national rules and names no registration law;
- `in-hr/2027.1` and `in-up/2027.1`: Haryana and Uttar Pradesh, which extend the national rules and
  require the Clinical Establishments registration number, labelled "CE Registration No.", on
  reports and bills.

Each file says it must be confirmed with the registering authority (plan §4.6) before the pilot.

**Read strictly, at startup.** The server reads every pack when it starts, and refuses to start if
a file has a field it doesn't know or lacks one it needs, if its path doesn't match its ID and
version, if it cites no source, or if the catalogue as a whole is inconsistent: a duplicate, an
extends that names no published version, more than one level of extends, anything but the national
pack at the root, the national pack naming a state, or two packs' newest versions naming one state.
The test suite runs the same reader in CI, so this takes the place of the separate JSON Schema guide
§5.7 described: one reader, with no second copy of the rules to drift. A pack carries only fields
something reads; the others in guide §5.7's example (rate display, waste authority, notifiable
diseases, signatory rules) arrive with the features that use them.

**A published version never changes.** Each version is recorded in `platform.rule_pack_version`
with a SHA-256 of its canonical content when first seen. The server won't start if a recorded
version's content now differs, or if a recorded version has gone from the files; a change is a new
version. The app's database role can't update a recorded row.

**Which pack a site follows.** A site follows the newest version of the pack that names its state,
by numeric version order, or of the national pack where no pack names its state. A state pack
inherits what it doesn't set from the national pack. The site doesn't yet store a version: when the
ops console can move sites between versions, each site will point to one (guide §22.3) and
`RulePackActivated` will be published. Until then a new version applies to every site of its state
when it is deployed, which is reviewed in its pull request and recorded in an ADR (plan §4.8).

**The site's details.** A site gains a postal address, up to 4 lines and 300 characters, and a
registration number, of letters, digits, spaces and `. / -`, up to 40 characters. The lab admin sets
them with a new permission, `platform.site.manage`, against the version loaded. A number is refused
where the site's pack names no registration law. The audit event records which of them changed, not
the values. `GET /platform/sites/{id}` returns the site with its pack, so screens label the number
as the pack does and explain the law.

## Consequences

- No code names a state: whether a report prints a registration number, and its label, come from
  the site's pack. Delhi switching to the Clinical Establishments Act is a new `in-dl` version.
- A pack that is wrong in any way stops the deployment before it serves a request, rather than
  printing a wrong document.
- Every site of a state moves to a new version together until sites carry their own version; that
  is enough for the pilot, which has one lab per state.
- The packs' legal content awaits confirmation with the authorities in Haryana and Uttar Pradesh,
  and Delhi's status needs checking each quarter (plan §4.8).
