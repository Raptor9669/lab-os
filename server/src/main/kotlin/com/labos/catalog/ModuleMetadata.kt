package com.labos.catalog

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The India base catalogue and each lab's catalogue (implementation guide §22.9). So far: the base
 * catalogue, imported from catalog/base/, and the mapping tool, with which a lab imports its own
 * test list and its pathologist approves the base test each test maps to.
 *
 * Still to come, in Phase 1: the lab's own tests, versions, ranges, formulas and rules, built on the
 * approved mappings.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Catalogue", allowedDependencies = ["platform"])
class ModuleMetadata
