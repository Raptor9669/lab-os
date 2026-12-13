package com.labos.saas

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Plans and entitlements (implementation guide §22.4, ADR-008): the plan catalogue, each lab's
 * subscription and the overrides on it. It implements the platform's `Entitlements`, which every
 * other module asks for a feature or a limit; nothing checks a plan's name.
 *
 * Still to come: usage metering, with the first metered limit (visits, in `orders`); support
 * sessions; and the tenant export.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "SaaS", allowedDependencies = ["platform"])
class ModuleMetadata
