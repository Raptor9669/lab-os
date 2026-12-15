package com.labos.specimen

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Samples, from their labels to their disposal (implementation guide §22.13). So far: making a
 * visit's labels draws a sample for each tube, with a 10-digit sample ID from its site's block, and
 * staff record each sample's collection, receipt and acceptance, which moves its tests to in process
 * (ADR-041).
 *
 * Still to come, in Phase 1: printing labels through Lab Connect, in transit, rejection and
 * recollection, the stability checks at receipt, storage, aliquots, downtime blocks and back-entry.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Specimen", allowedDependencies = ["platform", "identity", "catalog", "orders"])
class ModuleMetadata
