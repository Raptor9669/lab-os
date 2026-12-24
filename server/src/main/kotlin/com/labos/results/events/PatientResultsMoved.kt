package com.labos.results.events

import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * The results of a visit moved to another patient are now theirs (ADR-141), so what either's reports show
 * as earlier results may differ.
 */
data class PatientResultsMoved(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    val from: PatientId,
    val to: PatientId,
) : TenantEvent
