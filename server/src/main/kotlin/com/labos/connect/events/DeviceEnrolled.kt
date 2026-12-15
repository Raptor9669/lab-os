package com.labos.connect.events

import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A Lab Connect device enrolled at one of the lab's sites (ADR-042). */
data class DeviceEnrolled(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val deviceId: DeviceId,
    val siteId: SiteId,
) : TenantEvent
