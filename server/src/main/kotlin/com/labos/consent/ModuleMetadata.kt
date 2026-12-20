package com.labos.consent

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * DPDP notices, consent by purpose, withdrawal, rights requests, the breach register and records
 * of processing (implementation guide §22.8). So far: notice templates, which counsel approves;
 * each lab's notice, published from a template with the lab's own details; and consent by
 * purpose, captured against the exact notice version shown, with a one-time code to a mobile
 * number on the patient's record as evidence (ADR-030). Other modules ask [Consents] before they
 * act, and hear of changes through its events. It hears of identity's registrations in turn, to
 * report how many have consent, and of integration's sent and failed messages, to know which of a
 * breach's patients were told (ADR-034).
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Consent",
    allowedDependencies = ["platform", "identity", "identity :: events", "integration", "integration :: events"],
)
class ModuleMetadata
