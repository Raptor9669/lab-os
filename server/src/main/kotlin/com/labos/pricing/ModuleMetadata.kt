package com.labos.pricing

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Rate cards and prices (implementation guide §22.10). So far: the lab's walk-in rate card, whose
 * prices take effect from a moment and never change, and quotes at the walk-in rate (ADR-038).
 *
 * Still to come, in Phase 1: rate cards for schemes, companies, B2B clients and camps, packages,
 * and discounts with approval.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Pricing", allowedDependencies = ["platform", "catalog"])
class ModuleMetadata
