package com.labos.identity

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Each lab's patient master index (implementation guide §22.7): registering patients, finding
 * them in any script, and warning about likely duplicates. Patients are never linked across labs.
 * Other modules read patients through [Patients], and hear of new ones through its events. It also
 * keeps the lab's practitioner index, each known by their registration (ADR-018, ADR-057), which
 * visits read through [Practitioners]. The lab admin merges a duplicate into the record kept and
 * undoes it (ADR-059); other modules read a person's records together through [Patients.records].
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Identity", allowedDependencies = ["platform", "integration"])
class ModuleMetadata
