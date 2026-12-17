package com.labos.platform

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The shared base every other module builds on: tenants, sites and users; the tenant and actor
 * context; the audit chain; the policy layer; problem details and idempotency; tenant secrets,
 * sealed with each tenant's own keyset (ADR-061); and shared PCs, where staff switch back with a
 * PIN (ADR-060) (implementation guide §6.5, §8.3, §22.3).
 *
 * This package is the module's public API. Everything under `internal` is hidden from other
 * modules, and Spring Modulith fails the build if another module reaches into it.
 */
@PackageInfo
@ApplicationModule(displayName = "Platform", allowedDependencies = [])
class ModuleMetadata
