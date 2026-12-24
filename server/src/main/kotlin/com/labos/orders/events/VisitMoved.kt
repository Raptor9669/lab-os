package com.labos.orders.events

import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A visit made on the wrong patient was moved to the right one (ADR-141). It carries IDs only: a
 * listener that keeps the visit's patient, or read values against them, reads the visit again.
 */
data class VisitMoved(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    val from: PatientId,
    val to: PatientId,
) : TenantEvent
