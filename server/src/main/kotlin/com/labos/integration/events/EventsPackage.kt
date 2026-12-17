package com.labos.integration.events

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

/** The events the integration module publishes, which other modules may listen to. */
@PackageInfo
@NamedInterface("events")
class EventsPackage
