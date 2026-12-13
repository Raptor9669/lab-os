package com.labos.identity.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A lab registered a patient. It carries the ID only, never the patient's details (guide §5.4). */
data class PatientRegistered(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val patientId: PatientId,
) : TenantEvent
