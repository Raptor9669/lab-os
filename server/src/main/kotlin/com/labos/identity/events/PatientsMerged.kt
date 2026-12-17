package com.labos.identity.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A lab merged a duplicate record into the one kept (ADR-059). It carries the records' IDs only,
 * never the patient's details (guide §5.4).
 */
data class PatientsMerged(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val mergeId: UUID,
    val keptPatientId: PatientId,
    val mergedPatientId: PatientId,
) : TenantEvent
