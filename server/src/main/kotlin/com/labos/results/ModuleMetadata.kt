package com.labos.results

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Results (implementation guide §22.16, ADR-044): each accepted test's result, at the version of the
 * test ordered, with a result for each parameter; every value, from an analyzer or entered by hand,
 * as a revision that is never changed; each value reported to its decimals and flagged against the
 * range for the patient's sex and age; and technical validation, one test at a time or, when every
 * value is normal, a batch.
 *
 * Still to come, in Phase 1: the QC gate, calculations, delta checks, critical values with their
 * call log, reruns and dilutions, reflex tests, and manual-entry screens for each department.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Results",
    allowedDependencies = [
        "platform", "identity", "catalog", "orders", "specimen", "specimen :: events", "instruments", "instruments :: events",
    ],
)
class ModuleMetadata
