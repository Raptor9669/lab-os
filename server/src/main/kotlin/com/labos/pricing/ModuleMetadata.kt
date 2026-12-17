package com.labos.pricing

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Rate cards and prices (implementation guide §22.10). So far: the lab's walk-in rate card, whose
 * prices take effect from a moment and never change (ADR-038); rate cards for schemes, companies,
 * B2B clients and camps, with their own dated prices (ADR-051); package prices on each card
 * (ADR-052); quotes of tests and packages on any of them; and each billing role's discount limit,
 * which the lab admin sets (ADR-053).
 *
 * Still to come, in Phase 1: state price caps, once a state notifies them.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Pricing", allowedDependencies = ["platform", "catalog"])
class ModuleMetadata
