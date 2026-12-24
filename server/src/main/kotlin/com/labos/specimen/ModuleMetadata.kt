package com.labos.specimen

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Samples, from their labels to their disposal (implementation guide §22.13). So far: making a
 * visit's labels draws a sample for each tube, with a 10-digit sample ID from its site's block, and
 * staff record each sample's collection, receipt and acceptance, which moves its tests to in process
 * (ADR-041). A collected sample may be sent to the lab, at a temperature, and is in transit until it
 * is received; at receipt it is checked against its tests' stability limits, and the bench is warned
 * of those it is past (ADR-111).
 *
 * A visit's labels print on a label printer at its site, through Lab Connect (ADR-042). The bench
 * rejects a received sample for a coded reason instead of accepting it, which opens a task to
 * recollect it under a new sample ID, and the rejections count against the samples received
 * (ADR-063); from the open task the desk may send the patient one message asking them back
 * (ADR-087). The bench pours aliquots from accepted samples, each under its own sample ID, and the
 * tests an aliquot takes follow it (ADR-065). Once tested, an accepted sample is stored at a position in one of its site's racks,
 * kept for the days the lab sets for its tube, and then disposed of into a biomedical waste
 * category (ADR-064). The lab admin reserves downtime blocks of sample IDs for a site's pre-printed
 * labels, which labelling never draws from, and prints them; the samples of a visit back-entered
 * after an outage are entered with those IDs and their real times, as received (ADR-092). The
 * modules that test samples read them through [Specimens].
 *
 * Still to come: each lab's own label templates, and batch manifests (Phase 2).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Specimen",
    allowedDependencies = ["platform", "integration", "identity", "consent", "catalog", "orders", "orders :: events", "connect"],
)
class ModuleMetadata
