package com.labos.statutory

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Statutory records (implementation guide §22.19, ADR-109). For now, the biomedical-waste register:
 * each bag as it is closed, by category, and its handover to the treatment facility. The monthly
 * record, Form IV and disease notification come in Phase 2 (plan §8).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Statutory",
    allowedDependencies = ["platform"],
)
class ModuleMetadata
