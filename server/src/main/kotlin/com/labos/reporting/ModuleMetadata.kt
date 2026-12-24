package com.labos.reporting

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Reporting (implementation guide §22.17, ADR-046, ADR-047, ADR-048): a report for each visit,
 * drafted as its tests are validated and ready once every one is; the content a report must carry,
 * built once as a render model with every value formatted; the general template; previews rendered
 * to PDF by our Gotenberg image; the signatory engine; signatories' certificates; signing in batches
 * as PAdES-B-LTA versions kept in write-once storage, through each signatory's signing helper and
 * under the presence rule (ADR-049); the public verification page; and delivery (ADR-050): a link to
 * each signed version, by WhatsApp, SMS or email (ADR-081) with the patient's consent, opening the patient's report
 * page behind a check of their date of birth or a code. A lab may hold a signed report until its
 * visit's bill is paid, never one with a critical value (ADR-072). A signatory amends a signed
 * report: the next version replaces it, says why, and goes to everyone who had it (ADR-073). A
 * report shows the patient's earlier results of each test when the lab asks (ADR-075). A signatory
 * signs a draft as an interim report, and its final version replaces it (ADR-076). A signed version
 * prints a copy for the lab's pre-printed letterhead, exactly as signed (ADR-077). The general
 * template serves Phase 1's departments, by department when the lab asks (ADR-078); microbiology's
 * and histopathology's templates come with their modules. A sensitive report's results are seen only
 * by staff allowed to, and each view is audited (ADR-079). The desk prints a signed report on a
 * report printer at its site, through Lab Connect (ADR-082). A signed report that a corrected
 * record or an undone merge leaves saying something else is listed for its signatories (ADR-103).
 * Whoever still has to get a signed report, or be told that it was voided, is listed for the desk,
 * with why (ADR-142).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Reporting",
    allowedDependencies = [
        "platform", "identity", "identity :: events", "catalog", "orders", "orders :: events", "results", "results :: events",
        "connect", "connect :: events", "consent", "consent :: events", "integration", "integration :: events", "billing",
        "billing :: events", "quality", "specimen",
    ],
)
class ModuleMetadata
