package com.labos.results

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Results (implementation guide §22.16, ADR-044): each accepted test's result, at the version of the
 * test ordered, with a result for each parameter; every value, from an analyzer or entered by hand,
 * as a revision that is never changed; each value reported to its decimals and flagged against the
 * range for the patient's sex and age; and technical validation, one test at a time or, when every
 * value is normal, a batch. Values may be answers from a list or narratives (ADR-067); critical
 * values raise alerts whose calls are logged (ADR-068); reruns and dilutions are kinds of repeat
 * (ADR-069); a value is checked against the patient's last (ADR-070); calculated parameters follow
 * their formulas (ADR-071); a validated test is reopened for a report's amendment (ADR-073); and a
 * patient's earlier validated results of a test are read for cumulative reports (ADR-075). A
 * sensitive test's values are seen only by staff allowed to, and each opening is audited (ADR-079).
 * No test is validated while the QC gate holds it: a value of it came from an analyzer whose QC of
 * the test has a violation open (ADR-083). The lab's earlier results, imported from its old LIS,
 * are kept apart, never reported, and read by delta checks and cumulative reports (ADR-093).
 * A validated value may call for another test by its version's rule: a signatory approves or
 * declines it (ADR-112).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Results",
    allowedDependencies = [
        "platform", "integration", "integration :: events", "identity", "catalog", "orders", "orders :: events", "specimen",
        "specimen :: events", "instruments", "instruments :: events", "quality",
    ],
)
class ModuleMetadata
