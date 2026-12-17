package com.labos.identity.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A lab undid a merge: the merged record is its own again (ADR-059). It carries the records' IDs only. */
data class PatientsUnmerged(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val mergeId: UUID,
    val keptPatientId: PatientId,
    val mergedPatientId: PatientId,
) : TenantEvent
