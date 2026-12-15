package com.labos.connect.events

import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** The lab revoked a device (ADR-042): it is disconnected, and its certificates are refused from now on. */
data class DeviceRevoked(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val deviceId: DeviceId,
    val siteId: SiteId,
) : TenantEvent
