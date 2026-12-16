package com.labos.reporting

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Reporting (implementation guide §22.17, ADR-046, ADR-047, ADR-048): a report for each visit,
 * drafted as its tests are validated and ready once every one is; the content a report must carry,
 * built once as a render model with every value formatted; the general template; previews rendered
 * to PDF by our Gotenberg image; the signatory engine; signatories' certificates; signing in batches
 * as PAdES-B-LTA versions kept in write-once storage; and the public verification page.
 *
 * Still to come, in Phase 1: the signing helper's side of signing and the presence rule, then
 * WhatsApp delivery and the patient report page; every department's template, letterhead mode,
 * amendments, cumulative and interim reports, and holding for dues.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Reporting",
    allowedDependencies = ["platform", "identity", "catalog", "orders", "results", "results :: events"],
)
class ModuleMetadata
