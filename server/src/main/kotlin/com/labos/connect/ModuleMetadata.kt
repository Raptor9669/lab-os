package com.labos.connect

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * The cloud side of Lab Connect (implementation guide §11, §22.6, ADR-042): devices and the codes
 * they enrol with, the device CA's certificates, the channel each agent keeps open, and the print
 * jobs sent through it to the printers each device reaches. Other modules queue messages for a
 * device through [DeviceMessages], and the analyzer messages devices send go to the
 * [AnalyzerMessageReceiver] the instruments module provides (ADR-043).
 *
 * Still to come, in Phase 1: the signing helper and its sign requests, update notices, release
 * cohorts, offline alerts and report printing.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Connect", allowedDependencies = ["platform"])
class ModuleMetadata
