package com.labos.specimen

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Samples, from their labels to their disposal (implementation guide §22.13). So far: making a
 * visit's labels draws a sample for each tube, with a 10-digit sample ID from its site's block, and
 * staff record each sample's collection, receipt and acceptance, which moves its tests to in process
 * (ADR-041).
 *
 * A visit's labels print on a label printer at its site, through Lab Connect (ADR-042). The bench
 * rejects a received sample for a coded reason instead of accepting it, which opens a task to
 * recollect it under a new sample ID, and the rejections count against the samples received
 * (ADR-063). The modules that test samples read them through [Specimens].
 *
 * Still to come, in Phase 1: in transit, the stability checks at receipt, storage, aliquots,
 * downtime blocks, back-entry, and each lab's own label templates.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Specimen", allowedDependencies = ["platform", "identity", "catalog", "orders", "connect"])
class ModuleMetadata
