package com.labos.instruments

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The lab's analyzers (implementation guide §11.4, §22.14, ADR-043): each one, the Lab Connect
 * device that reaches it, and the dialect it speaks; the mappings of its codes to the lab's tests,
 * which a signatory approves; the order cache each analyzer's device answers host queries from;
 * every message an analyzer sends, kept with its frames; and the interface validation that takes
 * an analyzer live. Results of live analyzers that match an accepted sample's ordered test are
 * announced as [com.labos.instruments.events.InstrumentResultReceived]; those whose sample the lab
 * doesn't know wait in the unmatched queue, until a technologist assigns each to its sample, which
 * matches it again, or dismisses it with a reason (ADR-044). [Analyzers] tells the quality module
 * each analyzer's name and site and what it measures (ADR-083).
 *
 * Still to come, in Phase 1: quality-control results for the quality module, serial links, and
 * the dialects of the pilot's analyzers.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Instruments",
    allowedDependencies = ["platform", "connect", "catalog", "orders", "specimen", "specimen :: events"],
)
class ModuleMetadata
