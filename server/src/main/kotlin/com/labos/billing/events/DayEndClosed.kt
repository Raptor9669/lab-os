package com.labos.billing.events

import com.labos.billing.DayCloseId
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A staff member closed their day at a site (ADR-056), with whether what they counted differed. */
data class DayEndClosed(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val dayCloseId: DayCloseId,
    val siteId: SiteId,
    val userId: UserId,
    val date: LocalDate,
    val differs: Boolean,
) : TenantEvent
