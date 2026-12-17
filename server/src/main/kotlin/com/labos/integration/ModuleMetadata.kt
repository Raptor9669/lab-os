package com.labos.integration

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Adapters for outside services (implementation guide §12, §22.5). So far: text messages to
 * patients, which a use case queues in its own transaction and a job delivers after the commit,
 * announcing in `events` when one is sent or fails for good; and UPI payments through the lab's
 * own payment gateway, whose verified webhooks announce in `events` each payment confirmed
 * (ADR-062). Messaging provider accounts, eSign and the FHIR mapping come later.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(displayName = "Integration", allowedDependencies = ["platform"])
class ModuleMetadata
