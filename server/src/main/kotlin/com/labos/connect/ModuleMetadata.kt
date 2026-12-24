package com.labos.connect

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The cloud side of Lab Connect (implementation guide §11, §22.6, ADR-042): devices and the codes
 * they enrol with, the device CA's certificates, the channel each agent keeps open, and the print
 * jobs sent through it to the label and report printers each device reaches (ADR-082). Other
 * modules queue messages for a device through [DeviceMessages], and the analyzer messages devices
 * send go to the [AnalyzerMessageReceiver] the instruments module provides (ADR-043). Signing
 * helpers take sign requests through [SigningHelpers] (ADR-049).
 *
 * A device that stays offline while its site is open alerts the lab by email (ADR-121).
 *
 * Still to come, in Phase 1: update notices and release cohorts.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Connect", allowedDependencies = ["platform", "integration"])
class ModuleMetadata
