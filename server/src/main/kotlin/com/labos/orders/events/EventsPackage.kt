package com.labos.orders.events

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

/** The events the orders module publishes, which other modules may listen to. */
@PackageInfo
@NamedInterface("events")
class EventsPackage
