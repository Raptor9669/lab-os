package com.labos.identity.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A lab corrected a patient's name, sex or birth date (ADR-103). It carries the ID only, never the
 * patient's details (guide §5.4): a module that keeps a copy of them reads them again.
 */
data class PatientCorrected(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val patientId: PatientId,
    /** Whether the sex or the birth date changed, which reference ranges go by. */
    val clinical: Boolean,
) : TenantEvent
