package com.labos.reporting

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Reporting (implementation guide §22.17, ADR-046): a report for each visit, drafted as its tests
 * are validated and ready once every one is; the content a report must carry, built once as a
 * render model with every value formatted; the general template; and previews rendered to PDF by
 * our Gotenberg image.
 *
 * Still to come, in Phase 1: the signatory engine, signing with a DSC and verification by QR code
 * (iteration 1.4), then WhatsApp delivery and the patient report page; every department's template,
 * letterhead mode, amendments, cumulative and interim reports, and holding for dues.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Reporting",
    allowedDependencies = ["platform", "identity", "catalog", "orders", "results", "results :: events"],
)
class ModuleMetadata
