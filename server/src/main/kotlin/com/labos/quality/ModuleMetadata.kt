package com.labos.quality

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Quality (implementation guide §22.15, ADR-083). In Phase 1, internal quality control: the lab's
 * control materials, its own targets for each analyzer, test parameter and material, the Westgard
 * rules each test uses, the QC runs checked against them with Levey-Jennings charts, and the
 * violations of rejected runs, which hold the test's results from the analyzer until the corrective
 * action is recorded ([Quality]).
 *
 * Still to come, in Phase 1: QC values read from analyzers, NABL symbol control and the LIS
 * verification report.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Quality",
    allowedDependencies = ["platform", "catalog", "instruments"],
)
class ModuleMetadata
