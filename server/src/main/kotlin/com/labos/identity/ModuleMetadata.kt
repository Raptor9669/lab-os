package com.labos.identity

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Each lab's patient master index (implementation guide §22.7): registering patients, finding
 * them in any script, and warning about likely duplicates. Patients are never linked across labs.
 * Other modules read patients through [Patients], and hear of new ones through its events.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Identity", allowedDependencies = ["platform"])
class ModuleMetadata
