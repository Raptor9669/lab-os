package com.labos.analytics

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Analytics (implementation guide §22.18, ADR-086). In Phase 1, the TAT board of each site's tests
 * not yet authorised, against the catalogue's turnaround targets, and basic MIS: registrations,
 * collections, pending reports, turnaround times, rejections, critical calls and QC violations.
 *
 * It owns no tables: it reads the `rpt_*` views the other modules publish of their own rows, whose
 * jOOQ classes are generated into its own internal package, and so depends on no module's code but
 * platform's. Scheduled owner reports and central MIS come later.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Analytics",
    allowedDependencies = ["platform"],
)
class ModuleMetadata
