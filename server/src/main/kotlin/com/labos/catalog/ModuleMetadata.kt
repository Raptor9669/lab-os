package com.labos.catalog

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The India base catalogue and each lab's catalogue (implementation guide §22.9). So far: the base
 * catalogue, imported from catalog/base/; the mapping tool, with which a lab imports its own test
 * list and its pathologist approves the base test each test maps to; and the lab's own tests, in
 * versions the pathologist approves, with their parameters, reference ranges (ADR-037, ADR-110),
 * critical limits, delta rules, formulas (ADR-068, ADR-070, ADR-071), stability limits (ADR-111) and
 * reflex rules (ADR-112); and the lab's packages of tests, which the lab admin keeps (ADR-052).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Catalogue", allowedDependencies = ["platform"])
class ModuleMetadata
