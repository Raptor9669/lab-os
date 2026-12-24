# ADR-064: Sample storage and disposal

- **Status:** Proposed
- **Date:** 2026-12-19
- **Changes:** implementation guide §22.13 (what `specimen` owns: `storage_rack`, `storage`,
  `retention` and `disposal`, and the statuses Stored and Disposed). Builds on ADR-041 and ADR-063
- **Changed by:** ADR-147, which keeps a sample still needed, and lets a stored one be rejected

## Context

Guide §20.2 has August build "storage racks". Plan §3.6: "After testing, samples go to a rack and
position, so they can be found by barcode for repeats and add-on tests. The lab sets how long each
sample type is kept (for example, serum for a few days in the fridge). Disposal follows the
biomedical waste categories. Laboratory and microbiology waste is pre-treated on site before it
goes to the treatment facility (§4.4)." Guide §22.13 has `specimen` own `storage_location` (rack
and position), with the status "Accepted or Rejected → Stored → Disposed", and an API to "store and
retrieve".

## Decision

**Racks.** The lab admin adds each site's racks: a name unique among the site's racks in use, a
grid of 1 to 26 rows (A to Z) by 1 to 30 columns, and where it is kept: at room temperature, in the
fridge (2–8 °C) or the freezer. A position is its row's letter and column's number, such as B4. An
empty rack is retired, and its name may be used again. Racks are guide §22.13's
`storage_location`, named `storage_rack`.

**Storing.** The bench stores accepted samples of its sites in a rack of the sample's own site:
at the position they name, or else at the rack's first free one, row by row, so scanning tube after
tube fills the rack in order. A position holds one sample at a time; the database refuses a second.
Storing a stored sample again moves it. The sample becomes *Stored*, and its view says where it is
and since when, so a scan of its barcode finds it for a repeat or an add-on test. A stored sample
can still be tested: storage takes nothing from its acceptance.

**Retention.** For each tube type, the lab admin sets how many days a stored sample is kept, from
1 to 3650. A stored sample is *due for disposal* once its tube type's days have passed since it
was stored; a tube type with no days set keeps its samples until the lab disposes of them.

**Disposal.** The bench disposes of samples, one or many at once, recording the biomedical waste
category they went to under the Bio-Medical Waste Management Rules, 2016, Schedule I: yellow, red,
white (translucent) or blue. Which category a sample's waste belongs to, and its pre-treatment on
site, follow the lab's own procedure, so staff choose the category; Lab OS records it. A stored,
accepted or rejected sample can be disposed of; a disposal is final, frees the sample's position,
and makes the sample *Disposed*. Each disposal is audited. Lab OS lists the samples due at each
site, oldest first, for the bench to dispose of together.

**Permissions.** Storing and disposing are the bench's (technologist, signatory, lab admin), as is
seeing the samples due; adding and retiring racks and setting retention are the lab admin's.
Everyone who sees samples sees racks and where samples are.

## Consequences

- Rejected samples are disposed of too, without being stored.
- The bags the waste leaves in, and their handover, are the waste register's (ADR-109).
- A rack's grid size can't change once it is added: a different rack is a new one.
- Plan §3.6's records retention is a separate matter: the retention schedule (plan §4.7) applies to
  records, not tubes.
