package com.labos.consent

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * DPDP notices, consent by purpose, withdrawal, rights requests, the breach register and records
 * of processing (implementation guide §22.8). So far: notice templates, which counsel approves,
 * and each lab's notice, published from a template with the lab's own details.
 *
 * Consent capture comes next, citing the exact notice version shown; it brings in `identity`, for
 * the patient, and `integration`, for the OTP and the receipt.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Consent", allowedDependencies = ["platform"])
class ModuleMetadata
