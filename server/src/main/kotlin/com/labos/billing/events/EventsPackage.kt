package com.labos.billing.events

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

/** The events the billing module publishes, which other modules may listen to. */
@PackageInfo
@NamedInterface("events")
class EventsPackage
