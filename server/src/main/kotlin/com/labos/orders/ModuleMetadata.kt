package com.labos.orders

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Visits and the tests ordered at them (implementation guide §22.11). So far: the desk makes a
 * visit for a patient at a site with its tests, each at its active version and its price at the
 * walk-in rate or on the rate card chosen (ADR-051), its packages expanded into their tests at the
 * package's price (ADR-052), a copy of who the patient was then (ADR-039), and of the practitioner
 * who referred them, if any (ADR-057), which the desk corrects with a reason, each correction kept
 * (ADR-074). The desk attaches photos or PDFs of the prescription, each
 * kept unchanged as long as the report (ADR-058). The bench sends accepted tests to the reference
 * labs the lab admin keeps, and records the report each sends back (ADR-066). Each visit counts
 * against the lab's monthly visits. A visit done on paper during an outage is back-entered with when it
 * really happened and its paper bill number, and waits for the lab admin's review (ADR-092).
 * Other modules read visits through [Visits], as billing does to bill them (ADR-040), and move
 * their items on through [OrderItems], as accepting a sample does (ADR-041).
 *
 * Still to come, in Phase 1: adding and cancelling items, their later statuses and panels.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Orders",
    allowedDependencies = ["platform", "integration", "identity", "identity :: events", "catalog", "pricing"],
)
class ModuleMetadata
