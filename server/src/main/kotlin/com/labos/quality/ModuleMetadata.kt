package com.labos.quality

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Quality (implementation guide §22.15, ADR-083). In Phase 1, internal quality control: the lab's
 * control materials, its own targets for each analyzer, test parameter and material, the Westgard
 * rules each test uses, the QC runs checked against them with Levey-Jennings charts, and the
 * violations of rejected runs, which hold the test's results from the analyzer until the corrective
 * action is recorded ([Quality]). NABL symbol control: each site's accreditation and its scope,
 * which decide what reports claim ([Accreditations], ADR-084). The six-monthly LIS verification of
 * the analyzer's, stored and printed values, through what results and reporting provide
 * ([VerifiableResults], [PrintedValues], ADR-085). The parallel run's comparisons of the old LIS's
 * results with Lab OS's, through what results provides ([ComparableResults], ADR-094).
 *
 * QC values are entered, or read from the analyzers' own messages by the control IDs the lab sets up;
 * one that can't be recorded waits, with what it needs (ADR-123).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Quality",
    allowedDependencies = ["platform", "catalog", "instruments", "instruments :: events"],
)
class ModuleMetadata
